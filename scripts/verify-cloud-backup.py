"""Y7 end-to-end backup on two disposable cloud Compose projects."""
import argparse
import struct
import zlib
from contextlib import contextmanager, closing
import hashlib
import json
import os
from pathlib import Path
import secrets
import subprocess
import tempfile
import tarfile
import time
from unittest.mock import patch
import uuid

import requests

import cloud_backup as b
import cloud_monitor as m
import recovery as r
from budget_lab import Lab, ROOT, docker, assert_clean_project

def call(client, origin, method, path, **kwargs):
    response=client.request(method,origin+"/api/"+path,timeout=60,**kwargs)
    response.raise_for_status()
    return response

def fixture_avatar():
    # A tiny, synthetically generated RGB PNG, no external content.
    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag+data))
    return (b"\x89PNG\r\n\x1a\n" +
            chunk(b"IHDR",struct.pack(">IIBBBBB",2,2,8,2,0,0,0)) +
            chunk(b"IDAT",zlib.compress((b"\0"+bytes([180,40,60])*2)*2)) +
            chunk(b"IEND",b""))

def keypair(root, gpg):
    private=b.private_dir(root/"private-key",create=True)
    public=b.private_dir(root/"public-key",create=True)
    identity="MellTok isolated backup "+secrets.token_hex(4)
    cmd=[gpg,"--homedir",b.gpg_path(gpg,private),"--batch","--no-tty"]
    subprocess.run([*cmd,"--pinentry-mode","loopback","--passphrase","",
                    "--quick-generate-key",identity,"rsa2048","encr","1d"],check=True,stdout=subprocess.DEVNULL)
    listing=subprocess.check_output([*cmd,"--with-colons","--list-keys"]).decode()
    fingerprint=next(line.split(":")[9] for line in listing.splitlines() if line.startswith("fpr:"))
    key=subprocess.check_output([*cmd,"--export",fingerprint])
    subprocess.run([gpg,"--homedir",b.gpg_path(gpg,public),"--batch","--import"],input=key,check=True)
    return private,public,fingerprint

def lab_at(root, av, result, args):
    root.mkdir()
    result.mkdir()
    lab=Lab(root,av,result,reserve_host=True)
    lab.env.update(CLOUD_BACKEND_IMAGE=args.backend_image,CLOUD_WEB_IMAGE=args.web_image,
                   CLOUD_UPLOAD_CHECK_IMAGE=args.scanner_image,CLOUD_IMPORTER_IMAGE=args.helper_image,
                   APP_CLOSED_ACCESS="false")
    return lab

def project_for(lab,args):
    return b.Project(lab.name,lab.base/"empty.env",
                     [ROOT/"docker-compose.cloud.yml",ROOT/"docker-compose.cloud-budget.yml",lab.base/"limits.json"],
                     args.helper_image)

def cleanup(lab):
    # All IDs and volumes are unique Lab-created test projects.
    lab.compose("--profile","importer","down","-v","--timeout","8")
    for p in lab.monitors:
        p.wait(timeout=20)
    assert_clean_project(lab)

def fixture(project, message=101, raw=None):
    code="""
from pathlib import Path
import subprocess,hashlib,sqlite3,sys
from contextlib import closing
from cloud_backup import empty_state
media=Path('/videos')
mid=int(sys.argv[1])
video=media/f'tg_{mid}.mp4'
data=sys.stdin.buffer.read()
if data:
    with video.open('xb') as f: f.write(data)
else:
    subprocess.run(['ffmpeg','-v','error','-f','lavfi','-i','testsrc2=size=160x240:rate=12:duration=2','-an','-c:v','libx264','-threads','1',str(video)],check=True)
    data=video.read_bytes()
digest=hashlib.sha256(data).hexdigest()
preview=f'preview{mid}.jpg'
subprocess.run(['ffmpeg','-v','error','-i',str(video),'-frames:v','1',str(media/preview)],check=True)
state=Path('/state/import_state.sqlite3')
if not state.exists(): empty_state(state)
with closing(sqlite3.connect(state)) as db:
    db.execute('INSERT INTO imported_messages(message_id,file_name) VALUES(?,?)',(mid,video.name))
    db.execute("INSERT INTO import_jobs(message_id,status,file_name,file_hash,size_bytes) VALUES(?,'READY',?,?,?)",(mid,video.name,digest,len(data)))
    db.commit()
print(f"INSERT INTO videos(stored_file_name,original_file_name,size_bytes,file_hash,duration_sec,caption,category,tags,publication_rights,telegram_message_id,source_chat_id,preview_file_name) VALUES ('{video.name}','{video.name}',{len(data)},'{digest}',2,'Synthetic recovery clip','Demo','synthetic','AUTHORIZED',{mid},'fixture','{preview}');")
"""
    data=docker("run","--rm","-i","--network","none","--pull","never","--entrypoint","python",
                "--mount",f"type=bind,src={ROOT/'scripts'},dst=/scripts,readonly",
                "--mount",f"type=volume,src={project.volume('media_data')},dst=/videos",
                "--mount",f"type=volume,src={project.volume('importer_data')},dst=/state",
                "-e","PYTHONPATH=/scripts",project.helper,"-B","-c",code,str(message),input=raw or b"")
    project.query(data.decode())


def deletion_fixture(project,lab,state):
    import cloud_integrity as integrity
    fixture(project,message=100)
    old_id=int(project.query("select id from videos where telegram_message_id=100"))
    raw=docker("exec",project.cid("backend"),"cat","/videos/tg_100.mp4")
    digest=hashlib.sha256(raw).hexdigest()
    admin=requests.Session()
    admin.trust_env=False
    admin.headers["X-MellTok-Request"]="1"
    call(admin,lab.origin,"POST","auth/login",json={"username":"budget-admin","password":lab.password})
    call(admin,lab.origin,"DELETE",f"admin/videos/{old_id}")
    b.require(project.query(f"select count(*) from telegram_media_receipts where message_id=100 and video_id={old_id} and file_name='tg_100.mp4' and file_hash='{digest}' and size_bytes={len(raw)} and deleted_at is not null")=="1",
              "Missing committed deletion evidence")
    code="""
import asyncio,sys
from types import SimpleNamespace
import common,importer
data=sys.stdin.buffer.read()
assert common.CHAT_ID=='fixture' and not common.API_ID and not common.API_HASH
downloads=[]
def message(mid):
    async def download(file):
        downloads.append(mid)
        file.write(data)
    return SimpleNamespace(id=mid,media=True,video=True,post_author='Synthetic source',fwd_from=None,
        message='Synthetic recovery clip',file=SimpleNamespace(name='fixture.mp4',size=len(data),duration=2),download_media=download)
async def run():
    conn=common.db()
    counters=dict(downloaded=0,registered=0,skipped=0,previewed=0)
    try:
        assert await importer.process_message(conn,message(100),counters)
        assert await importer.process_message(conn,message(101),counters)
        assert downloads==[101] and counters['registered']==1 and counters['skipped']==1,counters
    finally:
        conn.close()
asyncio.run(run())
"""
    docker("run","--rm","-i","--pull","never","--network",lab.name+"_media",
        "--mount",f"type=volume,src={project.volume('media_data')},dst=/videos",
        "--mount",f"type=volume,src={project.volume('importer_data')},dst=/app/data",
        "-e","VIDEO_DIR=/videos","-e","DATA_DIR=/app/data","-e","SESSION_DIR=/tmp",
        "-e","BACKEND_URL=http://backend:8080","-e","TELEGRAM_CHAT=fixture",
        "-e","TELEGRAM_API_ID=","-e","TELEGRAM_API_HASH=","-e","IMPORT_TOKEN",
        "-e","IMPORT_STRICT_MEDIA=true","-e","IMPORT_AI_ENABLED=false","-e","MIN_FREE_STORAGE_BYTES=0",
        "--entrypoint","python",project.helper,"-B","-c",code,input=raw,
        env={**lab.env,"IMPORT_TOKEN":lab.env["IMPORT_TOKEN"]})
    new_id=int(project.query("select id from videos where telegram_message_id=101"))
    call(admin,lab.origin,"POST",f"admin/videos/{new_id}/upload-approval",
         json=dict(reviewed=True,acceptWarnings=True,publicationAuthorized=True))
    b.require(project.query("select count(*) from videos where telegram_message_id=100")=="0","Deleted video reappeared")
    b.require(call(admin,lab.origin,"GET",f"videos/{new_id}/file",headers={"Range":"bytes=0-63"}).status_code==206,
              "New original unavailable")
    report=integrity.run_check(project,state)
    b.require(not report["issues"],"Historical receipt blocks audit: "+str(report["issues"]))
    print("PASS D04: deleted A, exact same bytes as B, audit clean",flush=True)
    return old_id


def status(project):
    return project.query("select count(*) from videos; select count(*) from video_likes; select count(*) from video_favorites; select count(*) from collection_items; select count(*) from video_progress; select count(*) from users;")

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--av-database",type=Path,required=True)
    parser.add_argument("--gpg",default="gpg")
    parser.add_argument("--backend-image",default="melltok-backend:closed-access")
    parser.add_argument("--web-image",default="melltok-web:closed-access")
    parser.add_argument("--scanner-image",default="mt39-scan:test")
    parser.add_argument("--helper-image",default="mt39-telegram-importer:test")
    args=parser.parse_args()
    require=b.require
    require(args.av_database.is_dir(),"Prepared AV signatures required")
    out=ROOT/"build"/("cloud-backup-"+secrets.token_hex(5))
    out.mkdir(parents=True)
    start=time.monotonic()
    with tempfile.TemporaryDirectory(dir=ROOT/"build") as tmp:
        base=Path(tmp).resolve()
        source=lab_at(base/"source",args.av_database,out/"source",args)
        private,public,fingerprint=keypair(base,args.gpg)
        state=b.private_dir(base/"state",create=True)
        snapshots=b.private_dir(base/"snapshots",create=True)
        archives=b.private_dir(base/"archives",create=True)
        for folder in (snapshots,archives):
            (folder/".melltok-backup-target").write_text(source.name,encoding="utf8")
        try:
            source.start()
            source.compose("--profile","importer","create","--no-build","telegram-importer")
            with patch.dict(os.environ,source.env,clear=True):
                project=project_for(source,args)
                deleted_id=deletion_fixture(project,source,state)
                client=requests.Session()
                client.trust_env=False
                client.headers["X-MellTok-Request"]="1"
                member={"username":"backup-test-member","password":"fixture-password-123"}
                call(client,source.origin,"POST","auth/register",json=member)
                avatar=call(client,source.origin,"POST","auth/avatar",
                            files={"file":("synthetic.png",fixture_avatar(),"image/png")}).json()["avatar"]
                require(avatar.startswith("data:image/jpeg;base64,"),"Avatar was not normalized")
                vid=int(project.query("select id from videos where telegram_message_id=101"))
                call(client,source.origin,"POST",f"videos/{vid}/like")
                call(client,source.origin,"POST",f"videos/{vid}/favorite")
                call(client,source.origin,"POST",f"videos/{vid}/progress",
                     json={"positionSec":1,"durationSec":2,"watchedSec":1})
                call(client,source.origin,"POST","me/collections",json={"name":"Recovery","videoId":vid})
                expected=status(project)
                require(project.query("select count(*) from user_sessions")!="0","Expected session fixture")
                # Insert valid pending bytes only after quiesce so a live scanner cannot race the fixture.
                real_pause=project.paused
                ticket=str(uuid.uuid4())
                @contextmanager
                def paused_fixture(state):
                    with real_pause(state):
                        code="""
from pathlib import Path
import hashlib,sys
data=Path('/videos/tg_101.mp4').read_bytes()+b'fixture-pending'
Path('/videos/.manual-'+sys.argv[1]+'.pending').write_bytes(data)
print(len(data),hashlib.sha256(data).hexdigest())
"""
                        size,digest=docker("run","--rm","--network","none","--pull","never","--entrypoint","python",
                              "--mount",f"type=volume,src={project.volume('media_data')},dst=/videos",
                              project.helper,"-B","-c",code,ticket).decode().split()
                        project.query(f"""insert into manual_uploads(id,owner_id,request_id,original_name,extension,size_bytes,digest,status)
                            select '{ticket}',id,'{uuid.uuid4()}','test.mp4','mp4',{size},'{digest}','QUEUED' from users where role='ADMIN' limit 1""")
                        yield
                with patch.object(project,"paused",paused_fixture):
                    snapshot=b.backup(project,state,snapshots,archives,args.gpg,public,fingerprint)
                archive=archives/(snapshot.name+".gpg")
                require(not (state/"paused.json").exists(),"Pause marker remains")
                require(output_status(project)=="true","Source backend did not restart")
                require(project.query("select count(*) from user_sessions")!="0","Source session changed")
                restored_manifest=json.loads((snapshot/"manifest.json").read_text(encoding="utf8"))
                require(restored_manifest["pending"]==1 and restored_manifest["jobs"]==2,"Pending or Telegram fixture missing")
                # Snapshot directory no longer needed: subsequent checks use encrypted archive alone.
                for name in b.FILES:
                    (snapshot/name).unlink()
                snapshot.rmdir()
        finally:
            cleanup(source)
        # Entire original Compose project (including its PostgreSQL and media volumes) is gone.
        require(not docker("ps","-aq","--filter","label=com.docker.compose.project="+source.name).strip(),
                "Source containers remain")
        require(not docker("volume","ls","-q","--filter","label=com.docker.compose.project="+source.name).strip(),
                "Source volumes remain")
        restore_start=time.monotonic()
        recovered=b.private_dir(base/"decrypted",create=True)
        b.decrypt_snapshot(archive,recovered,args.gpg,private)
        b.restore_verify(recovered,test_user=True)
        target=lab_at(base/"target",args.av_database,out/"target",args)
        try:
            target.compose("--profile","importer","create","--no-build")
            target.compose("up","-d","--no-build","--wait","postgres")
            with patch.dict(os.environ,target.env,clear=True):
                destination=project_for(target,args)
                b.restore_to_empty(destination,recovered)
                require(status(destination)==expected,"Existing account/catalog state mismatch")
                require(destination.query(f"select count(*) from videos where id={deleted_id}")=="0","Deleted video restored")
                require(destination.query("select count(*) from telegram_media_receipts where message_id=100 and deleted_at is not null")=="1","Deletion receipt lost")
                require(destination.query("select count(*) from user_sessions")=="0","Session restored")
                require(destination.query("select count(*) from manual_uploads where id='"+ticket+"'")=="1","Queue row missing")
                try:
                    b.restore_to_empty(destination,recovered)
                except ValueError:
                    pass
                else:
                    raise RuntimeError("Restore overwrote non-empty DB")
            target.compose("up","-d","--no-build","--wait","--wait-timeout","210")
            verify=requests.Session()
            verify.trust_env=False
            verify.headers["X-MellTok-Request"]="1"
            call(verify,target.origin,"POST","auth/login",json=member)
            require(call(verify,target.origin,"GET","auth/me").json()["username"]==member["username"],"Account unavailable")
            require(call(verify,target.origin,"GET","auth/avatar").json()["avatar"]==avatar,"Avatar missing after restore")
            require(call(verify,target.origin,"GET",f"videos/{vid}/file",headers={"Range":"bytes=0-63"}).status_code==206,
                    "Restored media Range failed")
            require(call(verify,target.origin,"GET",f"videos/{vid}/preview").status_code==200,"Preview missing")
            require(call(verify,target.origin,"GET","videos/search?q=Synthetic").json()["items"],"Search unavailable")
            require(call(verify,target.origin,"GET","me/collections").json(),"Collection missing")
            with patch.dict(os.environ,target.env,clear=True):
                project=project_for(target,args)
                check_monitor(project,target,state,verify,vid,source.password)
        finally:
            cleanup(target)
        # Confirm integrity failure before restore and retain prior archive.
        damaged=base/"damaged.gpg"
        damaged.write_bytes(archive.read_bytes()[:-32])
        damaged_dir=b.private_dir(base/"damaged-output",create=True)
        try:
            b.decrypt_snapshot(damaged,damaged_dir,args.gpg,private)
        except (ValueError,tarfile.TarError,EOFError):
            pass
        else:
            raise RuntimeError("Damaged archive accepted")
        stats=dict(schema=restored_manifest["schema"],videos=restored_manifest["videos"],
                   ready=restored_manifest["jobs"],pending=restored_manifest["pending"],
                   encryptedBytes=archive.stat().st_size,restoreSeconds=round(time.monotonic()-restore_start,2),
                   totalSeconds=round(time.monotonic()-start,2),sourceRemoved=True,bootedRestoredSite=True,monitorChecks=True,deletionReceiptRoundtrip=True,avatarRoundtrip=True,
                   nonemptyTargetRejected=True,damagedArchiveRejected=True,cleanupVerified=True)
        (out/"result.json").write_text(json.dumps(stats,indent=2),encoding="utf8")
        print("PASS",json.dumps(stats),flush=True)

def check_monitor(project,lab,backup_state,viewer,vid,admin_password):
    require=b.require
    issues,unknown,counters,metrics=m.collect(project,{},backup_state,5*b.GIB)
    require(not issues and not unknown, "Healthy monitor reported an issue: "+str(issues))
    require("disk:backend" in metrics and "media-quota" in metrics and "queue" in metrics,"Missing metrics")
    ledger,_=m.transition({},issues,unknown,counters,metrics)
    admin=requests.Session()
    admin.trust_env=False
    admin.headers["X-MellTok-Request"]="1"
    call(admin,lab.origin,"POST","auth/login",json={"username":"budget-admin","password":admin_password})
    cid=project.cid("backend")
    project.volume("media_data")
    marker="/videos/.monitor-fixture-"+secrets.token_hex(8)
    limit=int(b.output("exec",cid,"printenv","MAX_STORAGE_BYTES"))
    try:
        # Sparse fixture tests logical quota without consuming host disk.
        docker("exec",cid,"truncate","-s",str(limit),marker)
        issues,unknown,counters,metrics=m.collect(project,ledger,backup_state,5*b.GIB)
        require(issues.get("media-quota",{}).get("level")=="critical","Quota monitor missed sparse bytes")
        ledger,events=m.transition(ledger,issues,unknown,counters,metrics)
        require(sum(x["key"]=="media-quota" for x in events)==1,"Quota alarm missing")
        ledger,events=m.transition(ledger,issues,unknown,counters,metrics)
        require(not events,"Duplicate quota alarm")
        raw=call(viewer,lab.origin,"GET",f"videos/{vid}/file").content+b"monitor-fixture"
        response=admin.post(lab.origin+"/api/admin/videos/upload-queue",
               files={"file":("quota.mp4",raw,"video/mp4")},data={"requestId":str(uuid.uuid4())},timeout=30)
        require(response.status_code==507 and response.json()["code"]=="STORAGE_QUOTA","Quota did not reject new upload")
        require(call(viewer,lab.origin,"GET",f"videos/{vid}/file",headers={"Range":"bytes=0-63"}).status_code==206,
                "Existing playback failed during quota pause")
    finally:
        docker("exec",cid,"rm","-f",marker)
    issues,unknown,counters,metrics=m.collect(project,ledger,backup_state,5*b.GIB)
    ledger,events=m.transition(ledger,issues,unknown,counters,metrics)
    require(any(x["key"]=="media-quota" and x["level"]=="recovered" for x in events),"Quota recovery not emitted")
    web=project.cid("web")
    try:
        docker("stop","-t","5",web)
        issues,unknown,counters,metrics=m.collect(project,ledger,backup_state,5*b.GIB)
        ledger,events=m.transition(ledger,issues,unknown,counters,metrics)
        require(any(x["key"]=="service:web" and x["level"]=="critical" for x in events),"Web outage not detected")
        ledger,events=m.transition(ledger,issues,unknown,counters,metrics)
        require(not events,"Duplicate outage message")
    finally:
        docker("start",web)
    for _ in range(30):
        if b.output("inspect","-f","{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}",web) in ("healthy","running"):
            break
        time.sleep(1)
    issues,unknown,counters,metrics=m.collect(project,ledger,backup_state,5*b.GIB)
    ledger,events=m.transition(ledger,issues,unknown,counters,metrics)
    require(any(x["key"]=="service:web" and x["level"]=="recovered" for x in events),"Web recovery not detected")
    issues,_,_,_=m.collect(project,ledger,backup_state,10**15)
    require(issues["disk:backend"]["level"]=="critical","Physical reserve alarm missing")
    # Real ENOSPC, but only on a four-MiB isolated tmpfs, never the host or catalog.
    code="""import errno
from pathlib import Path
p=Path('/scratch/old');p.write_bytes(b'old media')
try:
    Path('/scratch/new').write_bytes(b'x'*(8*1024**2))
except OSError as exc:
    assert exc.errno==errno.ENOSPC
else:
    raise RuntimeError('Expected ENOSPC')
assert p.read_bytes()==b'old media'
"""
    docker("run","--rm","--network","none","--pull","never","--memory","64m",
           "--tmpfs","/scratch:size=4m","--entrypoint","python",project.helper,"-B","-c",code)
    print("PASS monitor: quota/507, existing Range, disk threshold, outage/recovery/dedup, isolated ENOSPC",flush=True)

def output_status(project):
    return b.output("inspect","-f","{{.State.Running}}",project.cid("backend"))

if __name__=="__main__":
    main()
