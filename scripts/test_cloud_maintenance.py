from contextlib import contextmanager
from datetime import timedelta
import json
import os
import stat
from pathlib import Path
import tempfile
import time
import unittest
from unittest.mock import patch, Mock

import cloud_backup as b
import cloud_integrity as i
import cloud_monitor as m
import recovery as r

class BackupTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root=Path(self.tmp.name).resolve()

    def test_pending_hash_and_exact_name(self):
        ident="deadcafe-1234-4321-aaaa-123456789abc"
        path=self.root/f".manual-{ident}.pending"
        path.write_bytes(b"synthetic upload")
        row={"id":ident,"extension":"mp4","hash":r.checksum(path),"size":path.stat().st_size}
        self.assertEqual([path],b.pending_files(self.root,[row],set()))
        (self.root/f"upload_{ident}.mp4").write_bytes(b"other")
        with self.assertRaises(ValueError):
            b.pending_files(self.root,[row],set())

    def test_mount_marker_refuses_wrong_project(self):
        with patch.object(r,"private"):
            with self.assertRaises(ValueError):
                b.marker_directory(self.root,"test")
            (self.root/".melltok-backup-target").write_text("other")
            with self.assertRaises(ValueError):
                b.marker_directory(self.root,"test")
            (self.root/".melltok-backup-target").write_text("test")
            self.assertEqual(self.root,b.marker_directory(self.root,"test"))

    def test_restore_refuses_nonempty_volumes_before_writing(self):
        target=self.root/"target"
        source=self.root/"source"
        for root in (target,source):
            (root/r.MEDIA).mkdir(parents=True)
            (root/r.STATE).parent.mkdir(parents=True)
        (source/r.MEDIA/"video.mp4").write_bytes(b"new")
        (source/r.STATE).write_bytes(b"new-state")
        (target/r.STATE).write_bytes(b"old-state")
        with self.assertRaises(ValueError):
            b.restore_volumes(source,target)
        self.assertFalse(any((target/r.MEDIA).iterdir()))
        self.assertEqual(b"old-state",(target/r.STATE).read_bytes())

    def test_daily_skip_resumes_writers_before_checking(self):
        state=self.root/"state";state.mkdir()
        (state/"status.json").write_text(json.dumps({"success":m.now().isoformat(),"error":""}))
        root=self.root/"raw";root.mkdir()
        archive=self.root/"encrypted";archive.mkdir()
        project=Mock()
        self.assertIsNone(b.backup(project,state,root,archive,"gpg",self.root,"f"*40,daily=True))
        project.resume.assert_called_once_with(state)
        project.paused.assert_not_called()

    def test_lock_excludes_second_run(self):
        with b.lock(self.root):
            with self.assertRaisesRegex(ValueError,"already running"):
                with b.lock(self.root):
                    self.fail("Concurrent backup acquired lock")

    def test_snapshot_without_importer_only_allowed_for_no_telegram_records(self):
        source=self.root/"source";source.mkdir()
        folder=self.root/"snapshot";folder.mkdir()
        (folder/"source.json").write_text(json.dumps({"schema":"32","videos":[{"message":123}],"pending":[],"deletions":[]}))
        with self.assertRaisesRegex(ValueError,"Missing Telegram journal"):
            b.payload(source,folder)

    @unittest.skipUnless(hasattr(os, "chown"), "POSIX ownership required")
    def test_integrity_and_backup_handoff_mode_before_owner(self):
        # Emulate the isolated helper's capability limit: CHOWN transfers the
        # file, but chmod after surrendering ownership fails without FOWNER.
        handed = set()
        original_chmod = Path.chmod
        def chmod(path, mode, *args, **kwargs):
            if path in handed:
                raise PermissionError("chmod after ownership transfer")
            return original_chmod(path, mode, *args, **kwargs)
        def chown(path, uid, gid):
            self.assertEqual((1234, 5678), (uid, gid))
            self.assertEqual(0o600, stat.S_IMODE(path.stat().st_mode))
            handed.add(path)
        source=self.root/"source";source.mkdir()
        folder=self.root/"snapshot";folder.mkdir()
        (folder/r.DUMP).write_bytes(b"PGDMP")
        (folder/"source.json").write_text(json.dumps({"schema":"32","project":"test","videos":[],"pending":[],"deletions":[]}))
        audit=self.root/"audit";audit.mkdir()
        (audit/"catalog.json").write_text(json.dumps({"schema":"32","videos":[],"pending":[],"deletions":[]}))
        with patch.dict(os.environ,{"MELLTOK_SNAPSHOT_UID":"1234","MELLTOK_SNAPSHOT_GID":"5678"}), \
             patch.object(Path,"chmod",chmod), patch.object(os,"chown",chown), patch.object(i,"audit",return_value={"issues":{}}):
            i.helper(audit)
            b.payload(source,folder,reserve=0)
        self.assertEqual({audit/"result.json",folder/r.ARCHIVE,folder/"manifest.json"},handed)
        self.assertEqual({"issues":{}},json.loads((audit/"result.json").read_text()))
        r.verify(folder)

    def test_rotation_retains_two_and_never_removes_encrypted_archives(self):
        root=self.root/"raw";root.mkdir()
        encrypted=self.root/"encrypted";encrypted.mkdir()
        for idx in range(3):
            name=f"auto-2026120{idx+1}-000000-12345678"
            p=root/name;p.mkdir()
            for f in b.FILES:
                (p/f).write_text("fixture")
            import os
            os.utime(p/"manifest.json",(time.time()-30*86400,)*2)
            archive=encrypted/f"{name}.gpg"
            archive.write_bytes(b"ciphertext")
            archive.with_suffix(".gpg.json").write_text(json.dumps({"sha256":r.checksum(archive)}))
        with patch.object(b,"exact_snapshot") as verified:
            b.rotate(root,encrypted,14)
            self.assertEqual(3,verified.call_count)
        self.assertEqual(2,len(list(root.iterdir())))
        self.assertEqual(3,len(list(encrypted.glob("*.gpg"))))

class MonitorTests(unittest.TestCase):
    def test_disk_threshold(self):
        total=50*m.GIB
        self.assertEqual("critical",m.disk_alarm(5*m.GIB,total,5*m.GIB,"disk")["level"])
        self.assertEqual("warning",m.disk_alarm(9*m.GIB,total,5*m.GIB,"disk")["level"])
        self.assertIsNone(m.disk_alarm(20*m.GIB,total,5*m.GIB,"disk"))

    def test_first_backup_failure_and_stale(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder=Path(tmp)
            self.assertEqual("warning",m.backup_alarm(folder)["level"])
            (folder/"status.json").write_text(json.dumps({"success":"","error":"failure"}))
            self.assertEqual("critical",m.backup_alarm(folder)["level"])
            (folder/"status.json").write_text(json.dumps({"success":(m.now()-timedelta(hours=27)).isoformat(),"error":""}))
            self.assertEqual("critical",m.backup_alarm(folder)["level"])
            (folder/"status.json").write_text(json.dumps({"success":m.now().isoformat(),"error":""}))
            self.assertIsNone(m.backup_alarm(folder))

    def test_dedup_escalation_recovery_and_unknown(self):
        issue={"disk":m.alarm("warning","low")}
        state,events=m.transition({},issue,delivery=True)
        self.assertEqual(["warning"],[e["level"] for e in events])
        state,events=m.transition(state,{"disk":m.alarm("warning","lower")},delivery=True)
        self.assertEqual([],events)
        state,events=m.transition(state,{},{"disk"},delivery=True)
        self.assertEqual([],events)
        state,events=m.transition(state,{"disk":m.alarm("critical","full")},delivery=True)
        self.assertEqual(["critical"],[e["level"] for e in events])
        state,events=m.transition(state,{},delivery=True)
        self.assertEqual(["recovered"],[e["level"] for e in events])
        self.assertEqual(3,len(state["outbox"]))
        state,events=m.transition(state,{},delivery=True)
        self.assertEqual([],events)

    def test_failed_delivery_retries_same_id_without_new_alert(self):
        state,events=m.transition({},{"one":m.alarm("warning","test")},delivery=True)
        ident=events[0]["id"]
        send=Mock(side_effect=[OSError(),None])
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/"monitor.json"
            m.flush(state,path,send)
            self.assertEqual(ident,state["outbox"][0]["id"])
            m.flush(state,path,send)
            self.assertEqual([],state["outbox"])
            self.assertEqual(ident,send.call_args.args[0]["id"])
            self.assertEqual([],json.loads(path.read_text())["outbox"])

    def test_oom_restart_and_planned_pause(self):
        project=Mock()
        project.name="synthetic-project"
        project.cid.side_effect=lambda service,**kw: service
        project.query.return_value=json.dumps({"ai_count":15,"ai_age":30,"upload_count":0,"upload_age":0})
        old={"counters":{"postgres":{"id":"postgres","restarts":0,"oom":0},
                         "web":{"id":"web","restarts":0,"oom":0}}}
        def inspect(cid):
            return {"Running":True,"OOMKilled":False},1 if cid=="web" else 0
        def output(*args):
            if args[-1]=="/sys/fs/cgroup/memory.events":
                return "oom_kill 1" if args[1]=="postgres" else "oom_kill 0"
            if args[-1]=="MAX_STORAGE_BYTES":
                return "10000000"
            return "1024"
        with tempfile.TemporaryDirectory() as tmp:
            state=Path(tmp)
            (state/"status.json").write_text(json.dumps({"success":m.now().isoformat(),"error":""}))
            with patch.object(m,"inspect_state",side_effect=inspect), patch.object(m,"df",return_value=(20*m.GIB,50*m.GIB)), patch.object(b,"output",side_effect=output):
                issues,unknown,_,_=m.collect(project,old,state,5*m.GIB)
                self.assertEqual("critical",issues["restart:postgres"]["level"])
                self.assertEqual("warning",issues["restart:web"]["level"])
                self.assertEqual("warning",issues["queue-ai"]["level"])
                self.assertFalse(unknown)
                (state/"paused.json").write_text(json.dumps({"project":project.name,"containers":[["backend","fixture"]]}))
                issues,unknown,_,_=m.collect(project,old,state,5*m.GIB)
                self.assertNotIn("service:backend",issues)
                self.assertIn("service:backend",unknown)
                self.assertIn("disk:backend",unknown)

    def test_integrity_report_triggers_alert_only_when_required_or_bad(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder=Path(tmp)
            self.assertIsNone(m.integrity_alarm(folder))
            self.assertEqual("warning",m.integrity_alarm(folder,True)["level"])
            (folder/"integrity.json").write_text(json.dumps({"success":m.now().isoformat(),"error":"corrupt"}))
            self.assertEqual("warning",m.integrity_alarm(folder)["level"])
            (folder/"integrity.json").write_text(json.dumps({"success":m.now().isoformat(),"error":""}))
            self.assertIsNone(m.integrity_alarm(folder))

    def test_queue_requires_both_age_and_count(self):
        self.assertIsNone(m.queue_alarm(50,1,10,24,"AI"))
        self.assertIsNone(m.queue_alarm(1,48,10,24,"AI"))
        self.assertEqual("warning",m.queue_alarm(10,25,10,24,"AI")["level"])

if __name__=="__main__":
    unittest.main()
