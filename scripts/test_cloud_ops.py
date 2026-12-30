"""Fast checks for D17–D22. No daemon, production env or network."""
import os
import time
from datetime import datetime, timedelta, timezone
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

import check_cloud_budget as budget
import cloud_backup as b
import cloud_monitor as m


class OpsTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.state = Path(tmp.name).resolve()
        self.now = datetime(2026, 12, 30, 3, 15, tzinfo=timezone.utc)

    def test_budget_rejects_mismatch_and_low_reserve(self):
        services = {name: {"environment": dict(MAX_STORAGE_BYTES=budget.LIMIT,
                                                 MIN_FREE_STORAGE_BYTES=budget.RESERVE)}
                    for name in ("backend", "telegram-importer")}
        for name in services:
            for field in services[name]["environment"]:
                with self.subTest(name=name, field=field), patch.dict(services[name]["environment"], {field: 1}):
                    with self.assertRaises(ValueError):
                        budget.validate({"services": services})

    def test_window_rate_and_done(self):
        for hour, minute in [(23,59),(0,5),(3,14),(4,15)]:
            self.assertIsNone(b.daily_action(self.state,self.now.replace(hour=hour,minute=minute)))
        self.assertEqual("backup", b.daily_action(self.state,self.now))
        b.atomic_json(self.state/"daily.json",dict(started=self.now.isoformat()))
        b.atomic_json(self.state/"status.json",dict(success="",error="failed"))
        self.assertIsNone(b.daily_action(self.state,self.now+timedelta(seconds=899)))
        self.assertEqual("backup", b.daily_action(self.state,self.now+timedelta(minutes=15)))
        b.atomic_json(self.state/"status.json",dict(success=self.now.isoformat(),error=""))
        self.assertIsNone(b.daily_action(self.state,self.now+timedelta(minutes=15)))

    def project(self):
        project = object.__new__(b.Project)
        project.name = "test"
        project.check = Mock()
        project.cid = Mock(side_effect=lambda service: "a"*64 if service=="backend" else "b"*64)
        return project

    def mark(self, **kw):
        data = dict(project="test", containers=[["telegram-importer","b"*64],["backend","a"*64]])
        b.atomic_json(self.state/"paused.json", {**data,**kw})

    def test_resume_rejects_wrong_project_replaced_id_or_unknown_service(self):
        for invalid in [dict(project="other"),dict(containers=[["backend","c"*64]]),
                        dict(containers=[["telegram-importer","c"*64],["backend","a"*64]]),
                        dict(containers=[["web","a"*64]])]:
            self.mark(**invalid)
            with patch.object(b,"docker") as start, self.assertRaises(ValueError):
                self.project().resume(self.state)
            start.assert_not_called()
            self.assertTrue((self.state/"paused.json").exists())
            self.assertTrue((self.state/"recovery.json").exists())

    def test_backend_readiness_precedes_importer(self):
        self.mark()
        with patch.object(b,"docker") as start, patch.object(b.time,"sleep"), \
             patch.object(b,"output",side_effect=["false"]+["running"]*90), self.assertRaises(ValueError):
            self.project().resume(self.state)
        self.assertEqual(["a"*64],[c.args[1] for c in start.call_args_list])
        self.assertTrue((self.state/"paused.json").exists())
        with patch.object(b,"docker") as start, patch.object(b,"output",side_effect=["true","healthy","true","false","true"]):
            self.project().resume(self.state)
        self.assertEqual(["b"*64],[c.args[1] for c in start.call_args_list])
        self.assertFalse((self.state/"paused.json").exists())
        self.assertFalse((self.state/"recovery.json").exists())

    def test_resume_before_missing_archive_mount(self):
        self.mark(containers=[["backend","a"*64]])
        project = self.project()
        project.report = Mock()
        with patch.object(b,"docker") as start, patch.object(b,"output",side_effect=["false","healthy","true"]), \
             self.assertRaises(ValueError):
            b.backup(project,self.state,self.state/"missing",self.state/"absent","gpg",self.state,"f"*40)
        self.assertEqual(["a"*64],[c.args[1] for c in start.call_args_list])
        self.assertFalse((self.state/"paused.json").exists())
        project.report.assert_called_once()

    def test_failed_rotation_preserves_success_and_retries_only_cleanup(self):
        project = Mock(name="test")
        saved = dict(success=self.now.isoformat(),error="")
        b.atomic_json(self.state/"status.json",saved)
        with patch.object(b,"rotate",side_effect=OSError()), self.assertRaises(OSError):
            b.rotate_checked(self.state, self.state/"raw", self.state/"encrypted",14)
        self.assertEqual(saved, b.read_report(self.state/"status.json"))
        self.assertTrue(b.read_report(self.state/"rotation.json")["error"])
        with patch.object(b,"marker_directory",side_effect=lambda p,_:p), patch.object(b,"rotate") as rotate, \
             patch.object(b,"datetime",wraps=datetime) as clock:
            clock.now.return_value = self.now + timedelta(minutes=15)
            b.backup(project,self.state,self.state/"raw",self.state/"encrypted","gpg",self.state,"f"*40,daily=True)
            rotate.assert_called_once()
            project.paused.assert_not_called()
        self.assertFalse((self.state/"rotation.json").exists())

    def test_off_and_different_recipient_hold_delivery(self):
        issue = {"test":m.alarm("critical","synthetic")}
        state,events = m.transition({},issue,delivery=True,recipient="first")
        state,_ = m.transition(state,issue,delivery=False)
        state,_ = m.transition(state,issue,delivery=True,recipient="other")
        send = Mock()
        m.flush(state,self.state/"monitor.json",send,"other")
        send.assert_not_called()
        m.flush(state,self.state/"monitor.json",send,"first")
        self.assertEqual(events[0]["id"],send.call_args.args[0]["id"])
        self.assertEqual([],state["outbox"])

    def test_replacement_oom_unknown_and_growth(self):
        old = None
        state = {}
        for cid,value,expected in [("a",1,True),("b",1,True),("b",None,False),("b",1,False),
                                    ("b",2,True),("b",3,True),("c",None,False),("c",2,True)]:
            old,event=m.oom_sample(cid,old,0,value,False)
            issues={"oom":dict(m.alarm("critical","oom"),incident=event)} if event else {}
            state,changes=m.transition(state,issues,{"oom"} if value is None else set())
            self.assertEqual(expected,any(e["level"]=="critical" for e in changes))
            self.assertEqual(value,old["oom"])

    def test_partial_cleanup_rechecks_two_recent_encrypted_copies(self):
        raw, enc = self.state/"snapshots", self.state/"archives"
        raw.mkdir()
        enc.mkdir()
        originals = []
        for day in (1,2,3):
            folder = raw/f"auto-2026120{day}-000000-12345678"
            originals.append(folder)
            folder.mkdir()
            for filename in b.FILES:
                (folder/filename).write_bytes(b"fixture")
            os.utime(folder/"manifest.json",(time.time()-30*86400,)*2)
            encrypted = enc/(folder.name+".gpg")
            encrypted.write_bytes(b"ciphertext")
            b.atomic_json(encrypted.with_suffix(".gpg.json"),dict(sha256=b.r.checksum(encrypted)))
        with patch.object(b,"exact_snapshot"):
            with patch.object(Path,"unlink",side_effect=OSError()), self.assertRaises(OSError):
                b.rotate(raw,enc,14)
            pending = next(raw.glob(".rotating-*"))
            (pending/b.FILES[0]).unlink()
            encrypted.write_bytes(b"bad")
            with self.assertRaises(ValueError):
                b.rotate(raw,enc,14)
            self.assertTrue(pending.exists())
            encrypted.write_bytes(b"ciphertext")
            b.rotate(raw,enc,14)
        self.assertEqual(set(originals[1:]),set(raw.iterdir()))
        self.assertEqual(3,len(list(enc.glob("*.gpg"))))

    def test_legacy_outbox_is_not_assigned_to_new_recipient(self):
        old = {"id":"legacy"}
        state,_ = m.transition({"outbox":[old]}, {"disk":m.alarm("critical","test")},
                               delivery=True,recipient="new")
        send = Mock()
        m.flush(state,self.state/"state.json",send,"new")
        self.assertEqual("disk",send.call_args.args[0]["key"])
        self.assertEqual([old],state["outbox"])

    def test_d04_ambiguous_receipt_cannot_be_promoted_on_hash_alone(self):
        # The old READY row has no committed deletion evidence. Fail closed until Y2.
        digest="a"*64
        self.assertFalse(b.r.historical_job(self.state,1,"gone.mp4",digest,10,
                                           {1:"gone.mp4"},{2},{"new.mp4"},{digest}))

    def test_resume_unit_is_independent_of_archive_mounts(self):
        unit = (b.ROOT/"ops/systemd/melltok-cloud-resume.service").read_text()
        self.assertNotIn("RequiresMountsFor", unit)
        self.assertNotIn("/mnt/", unit)
        self.assertIn("WantedBy=multi-user.target", unit)
        self.assertIn("cloud_backup.py resume", unit)
