"""Y5: audit named volumes; explicitly repair only provable interrupted operations."""
import argparse
from collections import Counter, defaultdict
from contextlib import closing, nullcontext
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import sqlite3
import subprocess
import sys
import tempfile
import uuid

import cloud_backup as b
import recovery as r

ROOT=b.ROOT
MEDIA=Path("/source/storage/videos")
STATE=Path("/source/telegram-importer/data/import_state.sqlite3")
INDEX=Path("/source/index/clip-v3.sqlite")
EXTENSIONS={".mp4",".webm",".mov",".mkv",".m4v",".avi"}
IDENTITY="MEDIA_INTEGRITY"
TRASH_ID=re.compile(r"([a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12})_(.+)")
PENDING_NAME=re.compile(r"\.manual-[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\.pending")

def signature(path):
    if path.is_symlink() or not path.is_file():
        return None
    before=path.stat()
    descriptor=os.open(path,os.O_RDONLY|getattr(os,"O_NOFOLLOW",0)|getattr(os,"O_BINARY",0))
    with os.fdopen(descriptor,"rb") as stream:
        opened=os.fstat(stream.fileno())
        if (opened.st_dev,opened.st_ino)!=(before.st_dev,before.st_ino):
            raise ValueError("File replaced during scan; retry")
        digest=hashlib.file_digest(stream,"sha256").hexdigest()
    after=path.stat()
    if path.is_symlink() or (before.st_size,before.st_mtime_ns,before.st_ctime_ns,before.st_ino)!=(
            after.st_size,after.st_mtime_ns,after.st_ctime_ns,after.st_ino):
        raise ValueError("File changed during scan; retry")
    return digest,after.st_size

def jpeg(path):
    if path.is_symlink() or not path.is_file() or path.stat().st_size<4:
        return False
    with path.open("rb") as stream:
        prefix=stream.read(2)
        stream.seek(-2,os.SEEK_END)
        return prefix==b"\xff\xd8" and stream.read(2)==b"\xff\xd9"

def present(path):
    return path.exists() or path.is_symlink()

def evidence(videos):
    by_name=defaultdict(list)
    for video in videos:
        by_name[video["name"]].append(("original",video["hash"],video["size"],video["id"]))
        for key in ("preview","sheet"):
            if video[key]:
                by_name[video[key]].append(("image",None,None,video["id"]))
    return by_name

def sync_dir(path):
    if os.name!="nt":
        fd=os.open(path,os.O_RDONLY|os.O_DIRECTORY)
        try:
            os.fsync(fd)
        finally:
            os.close(fd)

def trash_restore(media, refs, repair, add):
    trash=media/".trash"
    if not trash.is_dir() or trash.is_symlink():
        if present(trash):
            add("unsafe_trash")
        return 0
    restored=0
    candidates=defaultdict(list)
    for path in trash.iterdir():
        match=TRASH_ID.fullmatch(path.name)
        if not match:
            if not re.fullmatch(r"[a-f0-9-]{36}\.json",path.name):
                add("unknown_trash",path.name)
            continue
        ident,name=match.groups()
        try:
            r.media_name(name)
        except ValueError:
            add("unknown_trash",path.name)
            continue
        candidates[name].append((path,trash/(ident+".json")))
    for name,options in candidates.items():
        dest=media/name
        expected=refs.get(name,[])
        if not expected:
            for path,_ in options:
                add("unreferenced_trash",path.name)
            continue
        if present(dest):
            for path,_ in options:
                add("trash_destination_exists",path.name)
            continue
        if len(options)!=1:
            add("ambiguous_trash",name)
            continue
        path,marker=options[0]
        if path.is_symlink() or not path.is_file():
            add("unsafe_trash",name)
            continue
        try:
            calculated=signature(path)
            known={(kind,digest,size) for kind,digest,size,_ in expected}
            if len(known)!=1:
                raise ValueError("Conflicting catalog references")
            kind,digest,size=next(iter(known))
            if kind=="original" and (digest,size)!=calculated:
                raise ValueError("Trash differs from catalog")
            if present(marker):
                if marker.is_symlink() or not marker.is_file() or marker.stat().st_size>8192:
                    raise ValueError("Unsafe journal marker")
                meta=json.loads(marker.read_text(encoding="utf8"))
                if (meta.get("format")!="melltok-delete-1" or meta.get("name")!=name
                        or meta.get("target")!=path.name or
                        (meta.get("sha256"),meta.get("size"))!=calculated):
                    raise ValueError("Trash differs from deletion journal")
            elif kind=="image":
                raise ValueError("No verifiable image journal")
            if kind=="image" and not jpeg(path):
                raise ValueError("Invalid image")
        except (ValueError,OSError,KeyError,TypeError):
            add("unverified_trash",name)
            continue
        if repair:
            # Linking does not overwrite; after fsync both paths reference the
            # same bytes. A process crash between link and unlink loses nothing.
            os.link(path,dest,follow_symlinks=False)
            sync_dir(media)
            if signature(dest)!=calculated:
                raise ValueError("Restored file changed")
            path.unlink()
            if marker.exists():
                marker.unlink()
            sync_dir(trash)
            restored+=1
        else:
            add("restorable_trash",name)
    # No automatic deletion of legacy trash, pending originals or orphan markers.
    target_ids={match.group(1) for path in trash.iterdir() if (match:=TRASH_ID.fullmatch(path.name))}
    for marker in trash.glob("*.json"):
        if not re.fullmatch(r"[a-f0-9-]{36}\.json",marker.name):
            add("unknown_trash",marker.name)
            continue
        if marker.stem not in target_ids:
            add("orphan_trash_marker",marker.name)
    return restored

def validate_media(media,videos,add):
    good,bad=set(),set()
    known={}
    images=set()
    for video in videos:
        vid=video["id"]
        try:
            name=r.media_name(video["name"])
            path=media/name
            sig=signature(path)
            if sig is None:
                add("missing_original",name)
                bad.add(vid)
            elif (video["hash"],video["size"])!=sig:
                add("corrupt_or_unverified_original",name)
                bad.add(vid)
            else:
                good.add(vid)
                known[name]=sig
        except (ValueError,OSError,TypeError):
            add("unverified_original",str(vid))
            bad.add(vid)
        for key in ("preview","sheet"):
            if video[key]:
                try:
                    name=r.media_name(video[key])
                    images.add(name)
                    if not jpeg(media/name):
                        add("missing_or_invalid_image",name)
                except (ValueError,OSError,TypeError):
                    add("missing_or_invalid_image",str(vid))
    return good,bad,known,images

def inspect_pending(media,pending,refs,add):
    referenced=set()
    for ticket in pending:
        ident=str(uuid.UUID(ticket["id"]))
        if ident!=ticket["id"] or ticket["extension"] not in ("mp4","webm","mov","mkv","m4v","avi"):
            add("pending_invalid",str(ticket["id"]))
            continue
        staged=f".manual-{ident}.pending"
        final=f"upload_{ident}.{ticket['extension']}"
        referenced.update((staged,final))
        candidates=[media/n for n in (staged,final) if present(media/n)]
        if len(candidates)!=1 or candidates[0].name in refs or signature(candidates[0])!=(ticket["hash"],ticket["size"]):
            add("pending_invalid",ident)
    return referenced

def check_imports(state,media,videos,known,repair,add,deletions=None):
    if not present(state):
        if deletions or any(v["message"] is not None for v in videos):
            add("missing_import_journal")
        return 0
    if state.is_symlink() or not state.is_file():
        add("unsafe_import_journal")
        return 0
    by_id={v["message"]:v for v in videos if v["message"] is not None}
    live_names={v["name"] for v in videos}
    live_hashes={v["hash"] for v in videos}
    repaired=0
    proofs=r.deletion_keys(deletions)
    try:
        # Serialize recovery and stale lease retirement with the importer's takeover protocol.
        context=closing(sqlite3.connect(state.resolve().as_uri()+"?mode=rw",uri=True,timeout=5)) if repair else r.stable_readonly(state)
        with context as db:
            db.row_factory=sqlite3.Row
            db.execute("BEGIN IMMEDIATE" if repair else "BEGIN")
            if db.execute("pragma integrity_check").fetchone()[0]!="ok":
                add("damaged_import_journal")
                return 0
            lease = r.import_lock_state(db)
            if lease == "active":
                add("import_lock_present")
                return 0
            if lease == "expired" and not repair:
                add("expired_import_lock")
            jobs={j["message_id"]:dict(j) for j in db.execute("select * from import_jobs")}
            messages=dict(db.execute("select message_id,file_name from imported_messages"))
            for mid,v in by_id.items():
                job=jobs.get(mid)
                proof=known.get(v["name"])
                if (repair and job and job["status"] in ("PROCESSING","FAILED")
                        and proof is not None and job["file_name"]==v["name"]
                        and (job["file_hash"],job["size_bytes"])==proof
                        and messages.get(mid,v["name"])==v["name"]):
                    db.execute("update import_jobs set status='READY',last_error=null,updated_at=CURRENT_TIMESTAMP where message_id=?",(mid,))
                    db.execute("insert into imported_messages(message_id,file_name) values(?,?) on conflict(message_id) do nothing",
                               (mid,v["name"]))
                    job["status"]="READY"
                    messages[mid]=v["name"]
                    repaired+=1
                if (not job or job["status"]!="READY" or job["file_name"]!=v["name"]
                        or job["file_hash"]!=v["hash"] or job["size_bytes"]!=v["size"]
                        or messages.get(mid)!=v["name"]):
                    add("telegram_catalog_mismatch",str(mid))
            ready={mid:j for mid,j in jobs.items() if j["status"]=="READY"}
            for mid,j in ready.items():
                if messages.get(mid)!=j["file_name"]:
                    add("telegram_receipt_mismatch",str(mid))
                elif r.historical_job(media,mid,j["file_name"],j["file_hash"],j["size_bytes"],
                                      messages, set(by_id),live_names,live_hashes,proofs):
                    continue
                elif known.get(j["file_name"])!=(j["file_hash"],j["size_bytes"]):
                    add("telegram_ready_without_verified_original",str(mid))
            for mid in messages.keys()-ready.keys():
                add("telegram_receipt_without_ready",str(mid))
            for mid,j in jobs.items():
                if j["status"] in ("DOWNLOADING","PROCESSING","FAILED"):
                    add("unfinished_import",str(mid))
            pause_valid=True
            try:
                r.check_paused(db)
            except ValueError:
                pause_valid=False
                add("paused_import_mismatch")
            if repair and lease == "expired":
                # Never retire a lease while an unverified interrupted operation
                # is still in flight. All journal changes commit together.
                if not pause_valid or any(j["status"] in ("DOWNLOADING", "PROCESSING") for j in jobs.values()):
                    add("expired_import_lock")
                else:
                    r.clear_expired_import_lock(db)
            db.commit()
    except (sqlite3.Error,ValueError,OSError,KeyError,TypeError):
        add("import_journal_check_failed")
        return 0
    return repaired

def check_index(index,known,add):
    if not present(index):
        return
    if index.is_symlink() or not index.is_file():
        add("index_invalid")
        return
    try:
        with closing(r.readonly(index)) as db:
            if db.execute("pragma quick_check").fetchone()[0]!="ok":
                add("index_invalid")
                return
            indexed={name:(digest,size) for name,digest,size in db.execute("select name,media_sha256,media_size from clips")}
        for name,value in indexed.items():
            if known.get(name)!=value:
                add("index_stale",name)
        for name in known.keys()-indexed.keys():
            add("index_missing",name)
    except (sqlite3.Error,OSError):
        add("index_invalid")

def audit(media,state,index,videos,pending,repair=False,*,deletions=None):
    issues=Counter()
    details=defaultdict(list)
    def add(key,detail=None):
        issues[key]+=1
        if detail is not None and len(details[key])<100:
            details[key].append(detail)
    if repair and (state.is_symlink() or (state.exists() and not state.is_file())):
        raise ValueError("Unsafe import journal; refuse offline repair")
    if repair and state.is_file():
        with r.stable_readonly(state) as db:
            if r.import_lock_state(db) == "active":
                raise ValueError("Live import lease; refuse all offline repair")
    refs=evidence(videos)
    restored=trash_restore(media,refs,repair,add)
    good,bad,known,images=validate_media(media,videos,add)
    pending_refs=inspect_pending(media,pending,refs,add)
    receipts=check_imports(state,media,videos,known,repair,add,deletions)
    for path in media.iterdir():
        name=path.name
        if path.is_symlink():
            add("symlink",name)
            continue
        if not path.is_file() or name in refs or name in pending_refs:
            continue
        if name.startswith(".conflict-"):
            add("publication_conflict",name)
        elif PENDING_NAME.fullmatch(name):
            add("orphan_manual_original",name)
        elif path.suffix.lower() in EXTENSIONS:
            add("orphan_video_original",name)
        elif path.suffix.lower() in (".jpg",".jpeg",".png",".webp"):
            add("orphan_image",name)
        elif name!=".manual-scan.lock" and not re.fullmatch(r"\.[a-f0-9]{32}\.part(?:\.reserve-\d+)?",name):
            add("unrecognized_file",name)
    check_index(index,known,add)
    return dict(issues=dict(issues),details=dict(details),good=sorted(good-bad),bad=sorted(bad),
                restored=restored,receipts_repaired=receipts,videos=len(videos),pending=len(pending),
                utc=datetime.now(timezone.utc).isoformat())

def helper(folder,repair=False):
    inputs=json.loads((folder/"catalog.json").read_text(encoding="utf8"))
    result=audit(MEDIA,STATE,INDEX,inputs["videos"],inputs["pending"],repair,
                 deletions=r.metadata_deletions(inputs))
    b.atomic_json(folder/"result.json",result)
    if "MELLTOK_SNAPSHOT_UID" in os.environ:
        os.chown(folder/"result.json",int(os.environ["MELLTOK_SNAPSHOT_UID"]),int(os.environ["MELLTOK_SNAPSHOT_GID"]))
        (folder/"result.json").chmod(0o600)

def foreign_key_violations(project):
    sql = r"""
    SELECT format(
      'SELECT json_build_object(''fk'', %L, ''violations'', count(*)) FROM %s t
       WHERE t.%I IS NOT NULL AND NOT EXISTS (SELECT FROM %s p WHERE p.%I=t.%I)',
      c.conname,c.conrelid::regclass,a.attname,c.confrelid::regclass,b.attname,a.attname)
    FROM pg_constraint c
    JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=c.conkey[1]
    JOIN pg_attribute b ON b.attrelid=c.confrelid AND b.attnum=c.confkey[1]
    WHERE c.contype='f' AND NOT c.convalidated AND cardinality(c.conkey)=1
      AND c.connamespace='public'::regnamespace
    \gexec
    """
    return sum(row["violations"] for row in b.rows(project.query(sql)))

def mark_unavailable(project,result):
    bad=[int(x) for x in result["bad"]]
    good=[int(x) for x in result["good"]]
    if bad:
        project.query("update videos set processing_status='FAILED',last_processing_error='MEDIA_INTEGRITY' "
                      "where processing_status='READY' and id in ("+",".join(map(str,bad))+")")
    if good:
        project.query("update videos set processing_status='READY',last_processing_error=null "
                      "where processing_status='FAILED' and last_processing_error='MEDIA_INTEGRITY' and id in ("+
                      ",".join(map(str,good))+")")

def publish_report(project,state,result,error=""):
    now=datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    target=state/"integrity.json"
    previous=json.loads(target.read_text(encoding="utf8")) if target.exists() else {}
    total=sum(result.get("issues",{}).values())
    message=error or ("Integrity issues require review" if total else "")
    result.update(checked=now,success=now if not message else previous.get("success",""),
                  error=message,completed=not error)
    b.atomic_json(target,result)
    folder=state/"integrity-report";folder.mkdir(exist_ok=True)
    (folder/"integrity.properties").write_text(
        f"checked={now}\nsuccess={result['success']}\nerror={message}\ndetails="
        +", ".join(f"{key}: {value}" for key,value in sorted(result.get("issues",{}).items()))+"\n",encoding="utf8")
    try:
        project.helper_run(["report"],[("bind",folder,"/report",True),
                          ("volume",project.volume("maintenance_data"),"/maintenance",False)],script="cloud_integrity.py")
    except Exception:
        print("Integrity report saved locally; diagnostics publication failed",file=sys.stderr)

def run_check(project,state,repair=False,daily=False):
    with b.lock(state):
        if daily and (state/"integrity.json").is_file():
            last=json.loads((state/"integrity.json").read_text(encoding="utf8"))
            if last.get("completed") and last.get("checked","")[:10]==datetime.now(timezone.utc).date().isoformat():
                return last
        if repair:
            project.resume(state)
        else:
            b.require(not (state/"paused.json").exists(),"Maintenance in progress")
        with tempfile.TemporaryDirectory(dir=state,prefix=".integrity-") as tmp:
            folder=b.private_dir(Path(tmp))
            media=project.volume("media_data")
            importer=project.volume("importer_data",optional=True)
            index=project.volume("search_index",optional=True)
            try:
                context=project.paused(state, repair_import=True) if repair else nullcontext()
                with context:
                    if repair:
                        project.check_no_writers(media,importer)
                    schema=project.query(r.SCHEMA)
                    videos=b.rows(project.query(r.CATALOG))
                    pending=b.rows(project.query(b.PENDING))
                    deletions=r.deletion_receipts(project.query,schema)
                    b.atomic_json(folder/"catalog.json",dict(schema=schema,videos=videos,pending=pending,deletions=deletions))
                    mounts=[("volume",media,"/source/storage/videos",not repair),
                            ("bind",folder,"/output",False)]
                    if importer:
                        mounts.append(("volume",importer,"/source/telegram-importer/data",not repair))
                    if index:
                        mounts.append(("volume",index,"/source/index",True))
                    project.helper_run(["repair-payload" if repair else "audit-payload"],mounts,script="cloud_integrity.py")
                    result=json.loads((folder/"result.json").read_text(encoding="utf8"))
                    if not repair:
                        b.require(not result["issues"].get("import_lock_present"),"Import busy; retry when idle")
                    b.require(videos==b.rows(project.query(r.CATALOG)) and pending==b.rows(project.query(b.PENDING))
                              and schema==project.query(r.SCHEMA) and deletions==r.deletion_receipts(project.query,schema),
                              "Catalog changed during audit; retry when idle")
                    violations=foreign_key_violations(project)
                    if violations:
                        result["issues"]["foreign_key_violations"]=violations
                    if repair:
                        project.check_no_writers(media,importer)
                        mark_unavailable(project,result)
                publish_report(project,state,result)
                print(json.dumps({k:v for k,v in result.items() if k not in ("details","good","bad")}),flush=True)
                return result
            except Exception:
                publish_report(project,state,{},"Integrity check incomplete; retry when idle")
                raise

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    sub=parser.add_subparsers(dest="action",required=True)
    for action in ("audit","repair"):
        p=sub.add_parser(action)
        p.add_argument("--project",required=True)
        p.add_argument("--env-file",required=True,type=Path)
        p.add_argument("--compose-file",type=Path,action="append")
        p.add_argument("--state-dir",required=True,type=Path)
        p.add_argument("--helper-image",default=b.HELPER)
        if action=="audit":
            p.add_argument("--daily",action="store_true")
    for action in ("repair-payload","audit-payload","report"):
        sub.add_parser(action)
    args=parser.parse_args()
    if args.action=="report":
        path=Path("/maintenance/integrity.properties")
        temp=path.with_name(".integrity-"+uuid.uuid4().hex)
        import shutil
        shutil.copyfile("/report/integrity.properties",temp)
        temp.replace(path)
        return
    if args.action.endswith("-payload"):
        helper(Path("/output"),args.action=="repair-payload")
        return
    project=b.Project(args.project,args.env_file,args.compose_file or
                      [ROOT/"docker-compose.cloud.yml",ROOT/"docker-compose.cloud-budget.yml"],args.helper_image)
    state=b.private_dir(args.state_dir,create=True)
    result=run_check(project,state,args.action=="repair",getattr(args,"daily",False))
    sys.exit(1 if result["issues"] and not getattr(args,"daily",False) else 0)

if __name__=="__main__":
    try:
        main()
    except (OSError,ValueError,KeyError,sqlite3.Error,subprocess.SubprocessError) as exc:
        print("Integrity check stopped: "+type(exc).__name__,file=sys.stderr)
        sys.exit(1)
