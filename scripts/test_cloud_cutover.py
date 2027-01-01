import copy
import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch
from contextlib import redirect_stderr
from io import StringIO
import tarfile

import prepare_local_cutover as local

import cloud_cutover as gate


class CutoverTests(unittest.TestCase):
    def setUp(self):
        self.src = dict(source="old", target="new", schema="30", archive="a"*64, sessions=5,
                        tables={name: "1|"+"b"*64 for name in gate.TABLES})
        self.dst = copy.deepcopy(self.src)
        self.dst["sessions"] = 0

    def test_equal_with_source_sessions(self):
        gate.compare(self.src, self.dst)

    def test_equal_counts_but_different_data(self):
        for name in gate.TABLES:
            with self.subTest(table=name), self.assertRaises(ValueError):
                gate.compare(self.src, dict(self.dst, tables={**self.dst["tables"], name: "1|"+"c"*64}))

    def test_v31_inventory_includes_history_and_page_markers(self):
        tables = {name: "1|"+"b"*64 for name in gate.tables_for("31")}
        source = dict(self.src, schema="31", tables=tables)
        target = dict(self.dst, schema="31", tables=dict(tables))
        gate.compare(source, target)
        for missing in ("video_user_revisions", "recommendation_pages"):
            incomplete = dict(target["tables"])
            incomplete.pop(missing)
            with self.assertRaises(ValueError):
                gate.compare(source, dict(target, tables=incomplete))

    def test_v32_inventory_requires_deletion_ledger(self):
        tables = {name: "1|"+"b"*64 for name in gate.tables_for("32")}
        source = dict(self.src,schema="32",tables=tables)
        target = dict(self.dst,schema="32",tables=dict(tables))
        gate.compare(source,target)
        target["tables"].pop("telegram_media_receipts")
        with self.assertRaisesRegex(ValueError,"Missing inventory table"):
            gate.compare(source,target)

    def test_v33_includes_user_avatar_in_whole_user_digest(self):
        tables = {name: "1|"+"b"*64 for name in gate.tables_for("33")}
        source = dict(self.src,schema="33",tables=tables)
        target = dict(self.dst,schema="33",tables=dict(tables))
        gate.compare(source,target)
        target["tables"]["users"] = "1|"+"c"*64
        with self.assertRaisesRegex(ValueError,"Different table: users"):
            gate.compare(source,target)

    def test_invalid_destination(self):
        for key, value in (("schema", "29"), ("archive", "c"*64), ("target", "old"), ("sessions", 1)):
            with self.subTest(key=key), self.assertRaises(ValueError):
                gate.compare(self.src, dict(self.dst, **{key: value}))

    def test_active_writer_blocks_capture(self):
        project = Mock()
        project.cid.side_effect = lambda name, **_: name == "backend"
        with self.assertRaises(ValueError):
            gate.capture(project, "30")
        project.query.assert_not_called()

    def test_failed_migration_or_other_client(self):
        for prefix in ("30\n1\n0\n0", "30\n0\n0\n1", "29\n0\n0\n0"):
            project = Mock()
            project.cid.return_value = None
            project.query.return_value = prefix + "\n1|hash"*len(gate.TABLES)
            with self.assertRaises(ValueError):
                gate.capture(project, "30")

    def test_requires_independent_pin_and_sidecar(self):
        with tempfile.TemporaryDirectory() as tmp:
            archive = Path(tmp)/"test.gpg"
            archive.write_bytes(b"synthetic")
            digest = hashlib.sha256(archive.read_bytes()).hexdigest()
            with self.assertRaises(ValueError):
                gate.pin(archive, digest)
            archive.with_suffix(".gpg.json").write_text(json.dumps({"sha256": digest}))
            gate.pin(archive, digest)
            with self.assertRaises(ValueError):
                gate.pin(archive, "a"*64)
            archive.write_bytes(b"damaged")
            with self.assertRaises(ValueError):
                gate.pin(archive, digest)

    def test_receipt_is_never_overwritten(self):
        with tempfile.TemporaryDirectory() as tmp:
            receipt = Path(tmp)/"source.json"
            gate.record(receipt, self.src)
            with self.assertRaises(FileExistsError):
                gate.record(receipt, self.dst)
            self.assertEqual(self.src, json.loads(receipt.read_text()))

    def test_command_refuses_wrong_or_missing_freeze_before_docker(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(gate, "Project") as project:
            archive = Path(tmp)/"test.gpg"
            archive.write_bytes(b"synthetic")
            digest = hashlib.sha256(archive.read_bytes()).hexdigest()
            archive.with_suffix(".gpg.json").write_text(json.dumps({"sha256": digest}))
            args = ["cutover", "source", "--source", "old", "--target", "new", "--schema", "30",
                    "--receipt", "unused", "--env-file", "unused", "--archive", str(archive), "--sha256", digest]
            with patch("sys.argv", args), redirect_stderr(StringIO()), self.assertRaises(SystemExit):
                gate.main()
            with patch("sys.argv", args+["--confirm-frozen", "new"]), self.assertRaises(ValueError):
                gate.main()
            project.assert_not_called()

    def test_refuse_unknown_local_schema_and_legacy_session_before_restore(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            original = root/"local"
            original.mkdir()
            dump, media = original/local.r.DUMP, original/local.r.ARCHIVE
            dump.write_bytes(b"PGDMP synthetic fixture")
            with tarfile.open(media, "w:gz") as tar:
                tar.addfile(tarfile.TarInfo("telegram-importer/sessions/example.session"))
            args = ["prepare", "--source", "old", "--target", "new", "--confirm-frozen", "old",
                    "--snapshot", str(original), "--archive", str(root/"test.gpg"), "--recipient", "unused",
                    "--work-dir", str(root), "--gpg-home", "unused", "--receipt", str(root/"receipt")]
            for version, reason in (("29", "V30"), ("30", "Unexpected member")):
                manifest = dict(format="melltok-1", utc="test", videos=0, jobs=0, schema=version,
                                sha256={p.name: local.r.checksum(p) for p in (dump, media)})
                (original/"manifest.json").write_text(json.dumps(manifest))
                with patch("sys.argv", args), patch.object(local.b, "restore_verify") as restore, \
                     patch.object(local.b, "private_dir", side_effect=Path), self.assertRaisesRegex(ValueError, reason):
                    local.main()
                restore.assert_not_called()
                self.assertFalse((root/"test.gpg").exists())
            for collision in ("test.gpg", "test.gpg.json"):
                with patch("sys.argv", args[:-1]+[str(root/collision)]), self.assertRaisesRegex(ValueError, "output paths"):
                    local.main()

    def test_writer_reappears_during_read(self):
        project = Mock()
        project.cid.side_effect = [None]*4 + ["web"]
        project.query.return_value = "30\n0\n0\n0" + "\n1|"*len(gate.TABLES)
        with self.assertRaisesRegex(ValueError, "Live service"):
            gate.capture(project, "30")
