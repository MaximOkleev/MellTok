from contextlib import closing
import json
from pathlib import Path
import sqlite3
import tempfile
import unittest
import uuid

import cloud_backup as b
import cloud_integrity as i
import recovery as r

class IntegrityTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root=Path(self.tmp.name).resolve()
        self.media=self.root/"media";self.media.mkdir()
        self.trash=self.media/".trash";self.trash.mkdir()
        self.state=self.root/"state.sqlite3"
        self.index=self.root/"index.sqlite3"

    def record(self,name="tg_101.mp4",message=101,preview=None):
        path=self.media/name
        path.write_bytes(b"synthetic-video")
        return {"id":1,"message":message,"name":name,"hash":r.checksum(path),"size":path.stat().st_size,
                "preview":preview,"sheet":None}

    def stage(self,name,with_marker=True):
        ident=str(uuid.uuid4())
        target=self.trash/(ident+"_"+name)
        source=self.media/name
        source.rename(target)
        if with_marker:
            marker=self.trash/(ident+".json")
            marker.write_text(json.dumps({"format":"melltok-delete-1","name":name,"target":target.name,
                "size":target.stat().st_size,"sha256":r.checksum(target)}))
        return target

    def audit(self,record=None,repair=False,pending=()):
        return i.audit(self.media,self.state,self.index,[record] if record else [],list(pending),repair)

    def test_daily_completed_audit_does_not_read_media_again(self):
        from datetime import datetime,timezone
        from unittest.mock import Mock
        state=self.root/"check";state.mkdir()
        (state/"integrity.json").write_text(json.dumps({"completed":True,"checked":datetime.now(timezone.utc).isoformat(),"issues":{}}))
        project=Mock()
        self.assertEqual({},i.run_check(project,state,daily=True)["issues"])
        project.volume.assert_not_called()

    def test_exact_rollback_restores_both_original_and_image_idempotently(self):
        v=self.record(message=None,preview="preview.jpg")
        (self.media/"preview.jpg").write_bytes(b"\xff\xd8frame\xff\xd9")
        video=self.stage(v["name"]);preview=self.stage("preview.jpg")
        first=self.audit(v)
        self.assertEqual(2,first["issues"]["restorable_trash"])
        self.assertTrue(video.is_file() and preview.is_file())
        repaired=self.audit(v,True)
        self.assertEqual(2,repaired["restored"])
        self.assertEqual({},repaired["issues"])
        self.assertEqual([1],repaired["good"])
        self.assertEqual(0,self.audit(v,True)["restored"])

    def test_unknown_or_corrupted_trash_is_never_overwritten_or_removed(self):
        v=self.record(message=None)
        trash=self.stage(v["name"])
        trash.write_bytes(b"tamper")
        report=self.audit(v,True)
        self.assertEqual([1],report["bad"])
        self.assertEqual(1,report["issues"]["unverified_trash"])
        self.assertTrue(trash.is_file())
        self.assertFalse((self.media/v["name"]).exists())
        (self.media/v["name"]).write_bytes(b"replacement")
        report=self.audit(v,True)
        self.assertEqual(1,report["issues"]["trash_destination_exists"])
        self.assertEqual(b"replacement",(self.media/v["name"]).read_bytes())
        self.assertTrue(trash.is_file())

    def test_committed_delete_never_resurrects_files_and_unknown_upload_is_retained(self):
        v=self.record(message=None)
        trash=self.stage(v["name"])
        orphan=self.media/(".manual-"+str(uuid.uuid4())+".pending")
        orphan.write_bytes(b"uncommitted source")
        report=self.audit(repair=True)
        self.assertEqual(1,report["issues"]["unreferenced_trash"])
        self.assertEqual(1,report["issues"]["orphan_manual_original"])
        self.assertFalse((self.media/v["name"]).exists())
        self.assertTrue(trash.is_file() and orphan.is_file())

    def test_import_committed_before_receipt_repairs_only_exact_identity(self):
        v=self.record()
        b.empty_state(self.state)
        with closing(sqlite3.connect(self.state)) as db:
            db.execute("insert into import_jobs(message_id,status,file_name,file_hash,size_bytes) values(101,'PROCESSING',?,?,?)",
                       (v["name"],v["hash"],v["size"]))
            db.commit()
        self.assertEqual(1,self.audit(v)["issues"]["telegram_catalog_mismatch"])
        fixed=self.audit(v,True)
        self.assertEqual(1,fixed["receipts_repaired"])
        self.assertEqual({},fixed["issues"])
        self.assertEqual(0,self.audit(v,True)["receipts_repaired"])
        with closing(sqlite3.connect(self.state)) as db:
            self.assertEqual(("READY",),db.execute("select status from import_jobs").fetchone())
            self.assertEqual((101,v["name"]),db.execute("select message_id,file_name from imported_messages").fetchone())

    def test_import_conflict_not_repaired(self):
        v=self.record()
        b.empty_state(self.state)
        with closing(sqlite3.connect(self.state)) as db:
            db.execute("insert into import_jobs(message_id,status,file_name,file_hash,size_bytes) values(101,'PROCESSING',?,?,?)",
                       (v["name"],"0"*64,v["size"]))
            db.commit()
        report=self.audit(v,True)
        self.assertEqual(0,report["receipts_repaired"])
        self.assertEqual(1,report["issues"]["telegram_catalog_mismatch"])
        self.assertTrue((self.media/v["name"]).is_file())

    def test_manual_queue_and_index_mismatch(self):
        v=self.record(message=None)
        ident=str(uuid.uuid4())
        pending_file=self.media/f"upload_{ident}.mp4"
        pending_file.write_bytes(b"new")
        pending={"id":ident,"extension":"mp4","hash":r.checksum(pending_file),"size":3}
        with closing(sqlite3.connect(self.index)) as db:
            db.execute("create table clips(name text, media_sha256 text, media_size int)")
            db.execute("insert into clips values(?,?,?)",(v["name"],"0"*64,v["size"]))
            db.commit()
        report=self.audit(v,pending=[pending])
        self.assertEqual(1,report["issues"]["index_stale"])
        self.assertNotIn("orphan_video_original",report["issues"])
        self.assertNotIn("pending_invalid",report["issues"])
        pending_file.write_bytes(b"changed")
        self.assertEqual(1,self.audit(v,pending=[pending])["issues"]["pending_invalid"])

if __name__=="__main__":
    unittest.main()
