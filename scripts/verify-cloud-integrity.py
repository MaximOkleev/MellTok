"""Force process failures only in one fresh, synthetic Compose project."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
import hashlib
import json
import os
from pathlib import Path
import secrets
import struct
import subprocess
import tempfile
import time
import uuid
from unittest.mock import patch

import requests

import cloud_backup as b
import cloud_integrity as i
import recovery as r
from budget_lab import Lab,ROOT,docker,assert_clean_project

def wait_for(predicate, seconds=100):
    deadline=time.monotonic()+seconds
    while time.monotonic()<deadline:
        result=predicate()
        if result:
            return result
        time.sleep(.25)
    raise RuntimeError("Timed out waiting for isolated crash boundary")

def session():
    s=requests.Session()
    s.trust_env=False
    s.headers["X-MellTok-Request"]="1"
    return s

def api(client,origin,method,path,**kwargs):
    response=client.request(method,origin+"/api/"+path,timeout=90,**kwargs)
    response.raise_for_status()
    return response

@contextmanager
def lock_table(project,table):
    assert table in ("videos","video_likes")
    pg=project.cid("postgres")
    label="integrity-lock-"+secrets.token_hex(8)
    sql=f"BEGIN; LOCK TABLE {table} IN SHARE MODE; SELECT pg_sleep(180);"
    proc=subprocess.Popen(["docker","exec","-e","PGAPPNAME="+label,pg,"psql","-XqAt","-v","ON_ERROR_STOP=1",
                           "-U","melltok","-d","melltok","-c",sql],stdout=subprocess.DEVNULL,stderr=subprocess.PIPE)
    statement=f"select a.pid from pg_stat_activity a join pg_locks l on l.pid=a.pid where a.application_name='{label}' and l.relation='{table}'::regclass and l.mode='ShareLock' and l.granted"
    try:
        pid=int(wait_for(lambda:project.query(statement),30))
    except BaseException:
        proc.kill()
        proc.wait()
        raise
    ended=False
    def release():
        nonlocal ended
        if not ended:
            project.query(f"select pg_terminate_backend({pid})")
            proc.wait(timeout=15)
            ended=True
    try:
        yield release
    finally:
        release()

def exists(cid,name):
    return subprocess.run(["docker","exec",cid,"test","-f","/videos/"+r.media_name(name)],
                          stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL).returncode==0

def restart(lab,project):
    # Lab has restart=no, so kill exposes a genuine persisted crash boundary.
    cid=project.cid("backend")
    b.require(b.output("inspect","-f","{{.State.Running}}",cid)=="false","Backend did not stop")
    lab.compose("start","backend")
    wait_for(lambda:b.output("inspect","-f","{{.State.Health.Status}}",cid)=="healthy",180)
    return cid

def kill(project):
    cid=project.cid("backend")
    project.check(cid,"backend")
    docker("kill","--signal","KILL",cid)
    wait_for(lambda:b.output("inspect","-f","{{.State.Running}}",cid)=="false")

def approve(client,lab,vid):
    api(client,lab.origin,"POST",f"admin/videos/{vid}/upload-approval",
        json=dict(reviewed=True,acceptWarnings=True,publicationAuthorized=True))

def manual_crash(lab,project,admin,raw):
    ticket=None
    with lock_table(project,"videos") as release:
        response=api(admin,lab.origin,"POST","admin/videos/upload-queue",
            files={"file":("synthetic.mp4",raw,"video/mp4")},data={"requestId":str(uuid.uuid4())})
        ticket=response.json()["id"]
        name=f"upload_{ticket}.mp4"
        wait_for(lambda:exists(project.cid("backend"),name) and
                 project.query(f"select status from manual_uploads where id='{ticket}'")=="SCANNING")
        b.require(project.query(f"select count(*) from videos where stored_file_name='{name}'")=="0",
                  "Registration unexpectedly committed")
        kill(project)
        release()
    restart(lab,project)
    vid=wait_for(lambda:project.query(f"select coalesce(video_id::text,'') from manual_uploads where id='{ticket}' and status='QUARANTINED'"),150)
    b.require(project.query(f"select count(*) from videos where stored_file_name='{name}'")=="1","Duplicate manual video")
    print("PASS manual upload crash between rename and DB commit",flush=True)
    return int(vid),name

def delete_crash(lab,project,admin,vid,name,commit=False):
    # Hold a table write lock after the file move, but before transaction completion.
    api(admin,lab.origin,"POST",f"videos/{vid}/like")
    cid=project.cid("backend")
    gate=None
    with ThreadPoolExecutor(max_workers=1) as pool, lock_table(project,"video_likes") as release:
        future=pool.submit(admin.delete,lab.origin+f"/api/admin/videos/{vid}",timeout=90)
        wait_for(lambda:not exists(cid,name))
        b.require(project.query(f"select count(*) from videos where id={vid}")=="1",
                  "Expected uncommitted delete")
        if commit:
            gate="fixture-"+secrets.token_hex(8)
            # Delay only the afterCompletion cleanup by claiming the isolated
            # storage-accounting gate after stageDelete has already returned.
            wait_for(lambda:subprocess.run(["docker","exec",cid,"test","!","-e","/videos/.melltok-capacity.lock"],stdout=subprocess.DEVNULL).returncode==0,10)
            docker("exec",cid,"sh","-ec",'mkdir /videos/.melltok-capacity.lock && touch "/videos/.melltok-capacity.lock/$1"',"--",gate)
            release()
            wait_for(lambda:project.query(f"select count(*) from videos where id={vid}")=="0",10)
        kill(project)
        release()
        try:
            future.result(timeout=30)
        except requests.RequestException:
            pass
    if gate:
        # Remove only the exact sentinel we created in the disposable volume.
        volume=project.volume("media_data")
        docker("run","--rm","--network","none","--pull","never","--entrypoint","python",
               "--mount",f"type=volume,src={volume},dst=/videos",project.helper,"-B","-c",
               "from pathlib import Path; import sys; p=Path('/videos/.melltok-capacity.lock'); f=p/sys.argv[1]; assert set(p.iterdir())=={f}; f.unlink(); p.rmdir()",gate)
    restart(lab,project)
    b.require(project.query(f"select count(*) from videos where id={vid}")==("0" if commit else "1"),
              "Unexpected database result after forced crash")
    print("PASS delete crash "+("after DB commit" if commit else "before DB commit"),flush=True)

def import_crash(lab,project,raw):
    code="""
import asyncio,os,sys
from types import SimpleNamespace
import common,importer,import_lease
acquire=import_lease.acquire
import_lease.acquire=lambda conn: acquire(conn,ttl=3)
data=sys.stdin.buffer.read()
assert common.CHAT_ID=='melltok_synthetic' and not common.API_ID and not common.API_HASH
async def download(file):file.write(data)
msg=SimpleNamespace(id=5501,media=True,video=True,post_author='Synthetic source',fwd_from=None,
  message='Synthetic crash import',file=SimpleNamespace(name='fixture.mp4',size=len(data),duration=2),download_media=download)
real=importer.update_job
def crash(conn,identity,status,**kw):
    if status=='READY':os._exit(99)
    return real(conn,identity,status,**kw)
importer.update_job=crash
conn=common.db()
asyncio.run(importer.process_message(conn,msg,dict(downloaded=0,registered=0,skipped=0,previewed=0)))
"""
    env=dict(lab.env,IMPORT_TOKEN=lab.env["IMPORT_TOKEN"])
    result=subprocess.run(["docker","run","--rm","-i","--pull","never","--network",lab.name+"_media",
        "--mount",f"type=volume,src={project.volume('media_data')},dst=/videos",
        "--mount",f"type=volume,src={project.volume('importer_data')},dst=/app/data",
        "--mount",f"type=bind,src={ROOT/'telegram-importer'},dst=/fixture,readonly",
        "-e","PYTHONPATH=/fixture","-e","VIDEO_DIR=/videos","-e","DATA_DIR=/app/data",
        "-e","SESSION_DIR=/tmp","-e","BACKEND_URL=http://backend:8080","-e","TELEGRAM_CHAT=melltok_synthetic",
        "-e","TELEGRAM_API_ID=","-e","TELEGRAM_API_HASH=","-e","IMPORT_TOKEN","-e","IMPORT_STRICT_MEDIA=true",
        "-e","IMPORT_AI_ENABLED=false","-e","MIN_FREE_STORAGE_BYTES=0",
        "--workdir","/fixture","--entrypoint","python",project.helper,"-B","-c",code],
        input=raw,env=env,stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=120)
    if result.returncode!=99:
        print(result.stderr.decode("utf8",errors="replace")[-2000:],file=__import__("sys").stderr)
        raise RuntimeError("Importer did not reach persisted crash boundary")
    vid=int(project.query("select id from videos where telegram_message_id=5501"))
    print("PASS importer process exited after PostgreSQL commit, before SQLite READY",flush=True)
    return vid

def write_media(project,name,data):
    r.media_name(name)
    cid=project.cid("backend")
    project.volume("media_data")
    subprocess.run(["docker","exec","-i",cid,"sh","-ec",'cat > "/videos/$1"',"--",name],input=data,check=True)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--av-database",type=Path,required=True)
    parser.add_argument("--backend-image",default="melltok-backend:integrity-y5")
    parser.add_argument("--web-image",default="melltok-web:closed-access")
    parser.add_argument("--helper-image",default="mt39-telegram-importer:test")
    parser.add_argument("--scanner-image",default="mt39-scan:test")
    args=parser.parse_args()
    b.require(args.av_database.is_dir(),"Prepared AV signatures required")
    out=ROOT/"build"/("cloud-integrity-"+secrets.token_hex(5))
    out.mkdir(parents=True)
    start=time.monotonic()
    with tempfile.TemporaryDirectory(dir=ROOT/"build") as tmp:
        base=Path(tmp).resolve()
        lab=Lab(base,args.av_database,out,reserve_host=True)
        lab.env.update(CLOUD_BACKEND_IMAGE=args.backend_image,CLOUD_WEB_IMAGE=args.web_image,
                       CLOUD_UPLOAD_CHECK_IMAGE=args.scanner_image,CLOUD_IMPORTER_IMAGE=args.helper_image,
                       APP_CLOSED_ACCESS="false")
        try:
            lab.start()
            lab.compose("--profile","importer","create","--no-build","telegram-importer")
            with patch.dict(os.environ,lab.env,clear=True):
                project=b.Project(lab.name,base/"empty.env",
                    [ROOT/"docker-compose.cloud.yml",ROOT/"docker-compose.cloud-budget.yml",base/"limits.json"],args.helper_image)
                state=b.private_dir(base/"check-state",create=True)
                admin=session()
                api(admin,lab.origin,"POST","auth/login",json=dict(username="budget-admin",password=lab.password))
                raw=docker("exec",lab.ids["upload-check"],"ffmpeg","-v","error","-f","lavfi","-i",
                    "testsrc2=size=176x256:rate=12:duration=2","-an","-c:v","libx264","-threads","1",
                    "-movflags","frag_keyframe+empty_moov","-f","mp4","pipe:1")
                vid,name=manual_crash(lab,project,admin,raw)
                # Same server-side session remains valid after process restart.
                approve(admin,lab,vid)
                b.require(api(admin,lab.origin,"GET",f"videos/{vid}/file",headers={"Range":"bytes=0-63"}).status_code==206,
                          "Verified media unavailable")
                delete_crash(lab,project,admin,vid,name,commit=False)
                first=i.run_check(project,state)
                b.require(first["issues"].get("restorable_trash",0)>=1,"Uncommitted trash not detected")
                fixed=i.run_check(project,state,True)
                b.require(fixed["restored"]>=1 and vid in fixed["good"],"Original not restored")
                b.require(project.query(f"select count(*) from video_likes where video_id={vid}")=="1","Reaction lost on rollback")
                b.require(api(admin,lab.origin,"GET",f"videos/{vid}/file",headers={"Range":"bytes=0-63"}).status_code==206,
                          "Restored media unavailable")
                # Same-size mutation invalidates served media and scheduled repair fail-closes catalogue.
                changed=bytes([raw[0]^1])+raw[1:]
                write_media(project,name,changed)
                rejected=admin.get(lab.origin+f"/api/videos/{vid}/file",headers={"Range":"bytes=0-63"},timeout=30)
                b.require(rejected.status_code==404,"Corrupt original served")
                bad=i.run_check(project,state,True)
                b.require(vid in bad["bad"] and project.query(f"select processing_status from videos where id={vid}")=="FAILED",
                          "Corrupt catalog row not withheld")
                write_media(project,name,raw)
                good=i.run_check(project,state,True)
                b.require(vid in good["good"] and project.query(f"select processing_status from videos where id={vid}")=="READY",
                          "Verified repaired row not restored")
                # Importer's HTTP succeeds; process exits before its SQLite commit.
                tgvid=import_crash(lab,project,raw+struct.pack(">I4sI",12,b"free",5501))
                time.sleep(4)  # Test lease expires after actual importer process death.
                pending=i.run_check(project,state)
                b.require(pending["issues"].get("telegram_catalog_mismatch",0)==1,"Lost receipt not detected")
                recovered=i.run_check(project,state,True)
                b.require(recovered["receipts_repaired"]==1 and not recovered["issues"],"Import receipt not recovered")
                b.require(i.run_check(project,state,True)["receipts_repaired"]==0,"Repair not idempotent")
                approve(admin,lab,tgvid)
                delete_crash(lab,project,admin,tgvid,"tg_5501.mp4",commit=True)
                final=i.run_check(project,state,True)
                b.require(final["issues"].get("unreferenced_trash",0)>=1 and final["restored"]==0,
                          "Committed deletion resurrected or trash destroyed")
                b.require(project.query(f"select count(*) from videos where id={tgvid}")=="0","Deleted row resurrected")
                b.require(api(admin,lab.origin,"GET",f"videos/{vid}/file",headers={"Range":"bytes=0-63"}).status_code==206,
                          "Unrelated original unavailable")
                stats=dict(schema=project.query(r.SCHEMA),manualCrash=True,deleteRollback=True,
                    deleteCommitted=True,corruptDenied=True,receiptRepaired=True,idempotent=True,
                    seconds=round(time.monotonic()-start,2))
        finally:
            lab.compose("--profile","importer","down","-v","--timeout","8")
            for p in lab.monitors:
                p.wait(timeout=20)
            assert_clean_project(lab)
        stats.update(cleanupVerified=True)
        (out/"result.json").write_text(json.dumps(stats,indent=2),encoding="utf8")
        print("PASS",json.dumps(stats),flush=True)

if __name__=="__main__":
    main()
