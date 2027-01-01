import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from types import SimpleNamespace
from unittest.mock import patch

import budget_lab

import cloud_rehearsal as c


class RehearsalTests(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root=Path(tmp.name)
        migrations=self.root/"backend/src/main/resources/db/migration"
        migrations.mkdir(parents=True)
        (migrations/"V32__fixture.sql").touch()
        (self.root/"build").mkdir()
        self.output=self.root/"summary.json"
        self.calls=[]

    def fake_result(self,command,**kwargs):
        self.assertTrue(kwargs["check"])
        name=Path(command[2]).stem
        self.assertEqual(name=="verify-cloud-backup","--gpg" in command)
        self.calls.append(name)
        scenario=next(x for x in c.SCENARIOS if x[0]==name)
        folder=self.root/"build"/(scenario[1]+"fresh")
        folder.mkdir()
        data={"schema":"32",**{flag:True for flag in scenario[2]},
              **{count:2 for count in scenario[3]},**{duration:1.5 for duration in scenario[4]},
              "secret":"should-never-be-uploaded","privatePath":"/private/key"}
        (folder/"result.json").write_text(json.dumps(data))

    def test_success_and_sanitized_artifact(self):
        self.assertEqual(0,c.rehearse(self.root,self.output,[],runner=self.fake_result))
        result=json.loads(self.output.read_text())
        self.assertEqual("success",result["status"])
        self.assertEqual([x[0] for x in c.SCENARIOS],self.calls)
        self.assertNotIn("secret",self.output.read_text())
        self.assertNotIn("/private/key",self.output.read_text())

    def test_failure_stops_next_stage_and_never_looks_green(self):
        def fail(command,**kwargs):
            self.calls.append(Path(command[2]).stem)
            raise subprocess.CalledProcessError(1,command,output="private output")
        self.assertEqual(1,c.rehearse(self.root,self.output,[],runner=fail))
        self.assertEqual(["verify-cloud-integrity"],self.calls)
        self.assertEqual("failed",json.loads(self.output.read_text())["status"])
        self.assertNotIn("private output",self.output.read_text())

    def test_successful_process_without_fresh_result_fails_closed(self):
        old=self.root/"build/cloud-integrity-old"
        old.mkdir()
        (old/"result.json").write_text("{}")
        self.assertEqual(1,c.rehearse(self.root,self.output,[],runner=lambda *a,**k:None))
        self.assertEqual("failed",json.loads(self.output.read_text())["status"])

    def test_backup_failure_after_successful_integrity_blocks_release(self):
        def runner(command,**kwargs):
            if Path(command[2]).stem=="verify-cloud-backup":
                raise subprocess.CalledProcessError(5,command)
            self.fake_result(command,**kwargs)
        self.assertEqual(1,c.rehearse(self.root,self.output,[],runner=runner))
        doc=json.loads(self.output.read_text())
        self.assertEqual("failed",doc["status"])
        self.assertEqual("verify-cloud-backup",doc["stage"])
        self.assertIn("verify-cloud-integrity",doc["scenarios"])

    def test_required_acceptance_and_schema(self):
        scenario=c.SCENARIOS[1]
        folder=self.root/"build"/(scenario[1]+"fresh");folder.mkdir()
        data={"schema":"32",**{flag:True for flag in scenario[2]},
              **{count:2 for count in scenario[3]},**{duration:1.5 for duration in scenario[4]}}
        for field,value in (("schema","31"),("cleanupVerified",False),("nonemptyTargetRejected",False),
                            ("damagedArchiveRejected",False),("bootedRestoredSite",False),("avatarRoundtrip",False),("ready",1)):
            (folder/"result.json").write_text(json.dumps(dict(data,**{field:value})))
            with self.subTest(field=field),self.assertRaises(ValueError):
                c.checked_result(self.root,scenario,set(),"32")

    def test_cleanup_queries_only_exact_disposable_project(self):
        lab=SimpleNamespace(name="mt39_abcdef01234567")
        label="label=com.docker.compose.project="+lab.name
        with patch.object(budget_lab,"docker",return_value=b"") as docker:
            budget_lab.assert_clean_project(lab)
            self.assertEqual(3,docker.call_count)
            for args in [call.args for call in docker.call_args_list]:
                self.assertEqual(("--filter",label),args[-2:])
                self.assertIn(args[0],("ps","volume","network"))
            with self.assertRaises(ValueError):
                budget_lab.assert_clean_project(SimpleNamespace(name="melltok"))
            self.assertEqual(3,docker.call_count)
        with patch.object(budget_lab,"docker",return_value=b"leftover"),self.assertRaises(RuntimeError):
            budget_lab.assert_clean_project(lab)

    def test_gate_in_real_process_never_accepts_failure_cancel_skip_or_missing(self):
        env=dict(os.environ)
        for job in c.GATES:
            env["GATE_"+job.upper().replace("-","_")]="success"
        env["GATE_CLOUD_EVIDENCE"]="true"
        cmd=[sys.executable,"-B",str(Path(c.__file__)),"gate"]
        self.assertEqual(0,subprocess.run(cmd,env=env,capture_output=True).returncode)
        self.assertNotEqual(0,subprocess.run(cmd,env=dict(env,GATE_CLOUD_EVIDENCE=""),capture_output=True).returncode)
        for status in ("failure","cancelled","skipped",None):
            bad=dict(env)
            if status is None:
                bad.pop("GATE_CLOUD_REHEARSAL")
            else:
                bad["GATE_CLOUD_REHEARSAL"]=status
            self.assertNotEqual(0,subprocess.run(cmd,env=bad,capture_output=True).returncode)


if __name__=="__main__":
    unittest.main()
