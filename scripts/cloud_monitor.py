"""Read-only, low-overhead cloud monitor. No extra long-running containers."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import sys
import time
import urllib.request
import urllib.error

import cloud_backup as b

BASE_SERVICES=("postgres","backend","web","upload-check")
GIB=1024**3

def alarm(level, message):
    return {"level":level,"message":message}

def now():
    return datetime.now(timezone.utc)

def disk_alarm(free,total,reserve,label):
    if free <= reserve:
        return alarm("critical",f"{label}: {free/GIB:.2f} GiB free; new writes may be blocked")
    if free <= reserve+max(2*GIB,total//10):
        return alarm("warning",f"{label}: {free/GIB:.2f} GiB free")
    return None

def backup_alarm(folder,max_age=26):
    try:
        data=json.loads((folder/"status.json").read_text(encoding="utf8"))
        if data.get("error"):
            return alarm("critical","Cloud backup failed; check the local backup report")
        stamp=datetime.fromisoformat(data["success"])
        age=(now()-stamp).total_seconds()/3600
        if age>=max_age:
            return alarm("critical",f"No successful backup for {age:.1f} hours")
        if age<0:
            return alarm("warning","Backup timestamp is in the future")
        return None
    except (OSError,ValueError,TypeError,KeyError):
        return alarm("warning","No verified local backup status")

def integrity_alarm(folder,required=False,max_age=26):
    path=folder/"integrity.json"
    if not path.is_file():
        return alarm("warning","No integrity check report") if required else None
    try:
        data=json.loads(path.read_text(encoding="utf8"))
        if data.get("error"):
            return alarm("warning","Media consistency check requires attention")
        stamp=datetime.fromisoformat(data["success"])
        if (now()-stamp).total_seconds()/3600>=max_age:
            return alarm("warning","Media consistency report is stale")
    except (OSError,ValueError,TypeError,KeyError):
        return alarm("warning","Invalid integrity check report")
    return None

def maintenance(project,folder):
    marker=folder/"paused.json"
    if not marker.is_file():
        return set(),False
    try:
        data=json.loads(marker.read_text(encoding="utf8"))
        if data["project"]==project and time.time()-marker.stat().st_mtime<2*3600:
            return {service for service,_ in data["containers"] if service in b.WRITERS},False
    except (OSError,ValueError,KeyError,TypeError):
        pass
    return set(),True

def df(cid,path):
    parts=b.output("exec",cid,"df","-Pk",path).splitlines()[-1].split()
    if len(parts)<6:
        raise ValueError("Invalid disk response")
    return int(parts[3])*1024,int(parts[1])*1024

def inspect_state(cid):
    state=json.loads(b.output("inspect","-f","{{json .State}}",cid))
    restarts=int(b.output("inspect","-f","{{.RestartCount}}",cid))
    return state,restarts

def queue_alarm(count,age,limit,hours,label):
    if count>=limit and age>=hours:
        return alarm("warning",f"{label}: {count} waiting; oldest {age:.1f} hours")
    return None

def oom_sample(cid, old, restarts, oom, killed):
    previous = old if old and old.get("id")==cid else {}
    baseline = previous.get("last_oom", previous.get("oom"))
    increased = oom is not None and oom > (baseline or 0)
    # A missing read must not reset the last known count. Keep the death flag
    # until Docker clears it, without emitting a fresh event on every poll.
    incident = None
    if increased or (killed and not previous.get("killed")):
        incident = secrets.token_hex(8)
    elif killed:
        incident = previous.get("incident")
    return dict(id=cid,restarts=restarts,oom=oom,last_oom=baseline if oom is None else oom,
                killed=killed,incident=incident), incident


def collect(project,previous,backup_state,reserve,archive_dirs=(),expected=(),
            queue_limit=10,queue_hours=24,require_integrity=False):
    issues={}
    unknown=set()
    counters={}
    metrics={}
    paused,stale=maintenance(project.name,backup_state)
    if stale:
        issues["maintenance"]=alarm("critical","Maintenance pause marker is stale; check writer recovery")
    if (backup_state/"recovery.json").exists():
        issues["writer-recovery"]=alarm("critical","Writer recovery failed; inspect pause marker")
    if (backup_state/"rotation.json").exists():
        issues["backup-rotation"]=alarm("warning","Snapshot cleanup incomplete; check free space")
    if (item:=backup_alarm(backup_state)):
        issues["backup"]=item
    if (item:=integrity_alarm(backup_state,require_integrity)):
        issues["integrity"]=item
    for i,where in enumerate(archive_dirs):
        key=f"backup-disk-{i}"
        try:
            if (where/".melltok-backup-target").read_text(encoding="utf8").strip()!=project.name:
                raise ValueError("Backup mount unavailable")
            usage=shutil.disk_usage(where)
            metrics[key]={"free":usage.free,"total":usage.total}
            if (item:=disk_alarm(usage.free,usage.total,reserve,"Backup storage")):
                issues[key]=item
        except (OSError,ValueError):
            issues[key]=alarm("critical","Backup storage is unavailable")

    for service in dict.fromkeys((*BASE_SERVICES,*expected)):
        key=f"service:{service}"
        restart_key=f"restart:{service}"
        if service in paused:
            # Do not generate a false outage/recovery during intentional maintenance.
            unknown.update((key,restart_key))
            continue
        try:
            cid=project.cid(service,optional=True)
            if not cid:
                issues[key]=alarm("critical",f"{service}: expected container missing")
                unknown.update((restart_key,"disk:"+service))
                if service=="backend":
                    unknown.add("media-quota")
                continue
            state,restarts=inspect_state(cid)
            old=previous.get("counters",{}).get(service)
            oom=None
            if state["Running"]:
                try:
                    values=dict(line.split() for line in b.output("exec",cid,"cat","/sys/fs/cgroup/memory.events").splitlines())
                    if "oom_kill" in values:
                        value=int(values["oom_kill"])
                        oom=value if value>=0 else None
                except (OSError,ValueError,subprocess.SubprocessError):
                    # Some supported Linux hosts use a different cgroup layout.
                    oom=None
            counter,incident=oom_sample(cid,old,restarts,oom,bool(state.get("OOMKilled")))
            counters[service]=counter
            if oom is None:
                unknown.add(restart_key)
            unhealthy=(state.get("Health") or {}).get("Status")=="unhealthy"
            if not state["Running"] or unhealthy:
                issues[key]=alarm("critical",f"{service}: unavailable")
            if incident:
                issues[restart_key]=dict(alarm("critical",f"{service}: out-of-memory event"),incident=incident)
            elif old and old["id"]==cid and restarts>old["restarts"]:
                issues[restart_key]=alarm("warning",f"{service}: unexpected restart")
            if service in ("backend","postgres") and state["Running"]:
                dkey="disk:"+service
                try:
                    path="/videos" if service=="backend" else "/var/lib/postgresql/data"
                    free,total=df(cid,path)
                    metrics[dkey]={"free":free,"total":total}
                    if (item:=disk_alarm(free,total,reserve,service+" disk")):
                        issues[dkey]=item
                    if service=="backend":
                        limit=int(b.output("exec",cid,"printenv","MAX_STORAGE_BYTES"))
                        # Logical sizes match StorageCapacity, including sparse
                        # files, partial uploads and trash. Never print filenames.
                        sizes=b.output("exec",cid,"sh","-ec",
                            "find /videos -maxdepth 1 -type f -exec stat -c %s {} +; "
                            "if [ -d /videos/.trash ]; then find /videos/.trash -maxdepth 1 -type f -exec stat -c %s {} +; fi")
                        used=sum(int(line) for line in sizes.splitlines())
                        metrics["media-quota"]={"used":used,"limit":limit}
                        if limit>0 and used>=limit:
                            issues["media-quota"]=alarm("critical","Media quota exhausted")
                        elif limit>0 and used>=limit*0.9:
                            issues["media-quota"]=alarm("warning","Media quota above 90 percent")
                except (OSError,ValueError,subprocess.SubprocessError):
                    issues["probe:"+service]=alarm("warning",f"{service}: storage probe failed")
                    unknown.update((dkey,"media-quota") if service=="backend" else (dkey,))
            elif service in ("postgres","backend"):
                unknown.add("disk:"+service)
                if service=="backend":
                    unknown.add("media-quota")
        except (OSError,ValueError,KeyError,subprocess.SubprocessError):
            issues[key]=alarm("critical",f"{service}: health probe failed")
            unknown.update((restart_key,"disk:"+service))
            if service=="backend":
                unknown.add("media-quota")

    if "backend" in paused:
        unknown.update(("disk:backend","media-quota","probe:backend"))
    try:
        data=json.loads(project.query("""
        select json_build_object(
            'ai_count',(select count(*) from video_ai_job_items where status in ('PENDING','RUNNING')),
            'ai_age',coalesce((select extract(epoch from (now()-min(created_at)))/3600 from video_ai_jobs where status in ('QUEUED','PROCESSING')),0),
            'upload_count',(select count(*) from manual_uploads where status in ('QUEUED','SCANNING')),
            'upload_age',coalesce((select extract(epoch from (now()-min(created_at)))/3600 from manual_uploads where status in ('QUEUED','SCANNING')),0)
        )
        """))
        metrics["queue"]=data
        if (item:=queue_alarm(data["ai_count"],data["ai_age"],queue_limit,queue_hours,"AI queue")):
            issues["queue-ai"]=item
        if (item:=queue_alarm(data["upload_count"],data["upload_age"],1,1,"Manual upload queue")):
            issues["queue-upload"]=item
    except (ValueError,KeyError,OSError,subprocess.SubprocessError):
        issues["queue-probe"]=alarm("warning","Queue monitoring unavailable")
        unknown.update(("queue-ai","queue-upload"))
    return issues,unknown,counters,metrics

def transition(previous, issues, unknown=(), counters=None, metrics=None, delivery=False, recipient=None):
    old=previous.get("active",{})
    active=dict(issues)
    for key in unknown:
        if key in old and key not in active:
            active[key]=old[key]
    events=[]
    stamp=now().isoformat()
    for key in sorted(old.keys()|active.keys()):
        before,after=old.get(key),active.get(key)
        if before and after and before["level"]==after["level"] and before.get("incident")==after.get("incident"):
            continue
        if after:
            level,message=after["level"],after["message"]
        else:
            level,message="recovered",f"Recovered: {key}"
        events.append({"id":secrets.token_hex(8),"utc":stamp,"key":key,"level":level,"message":message})
    saved=dict(previous)
    saved.update(checked=stamp,active=active,metrics=metrics or {},counters={**previous.get("counters",{}),**(counters or {})})
    # Journal always gets transitions. Only queue actual delivery when owner has
    # configured it; a retry uses the same event id instead of re-emitting alarms.
    pending=list(previous.get("outbox",[]))
    if delivery:
        # Never relabel older entries, including unbound events from earlier versions.
        for event in events:
            if len(pending)<999:
                pending.append(dict(event, recipient=recipient))
            elif len(pending)==999:
                pending.append({"id":secrets.token_hex(8),"utc":stamp,"key":"delivery-backlog",
                                "level":"warning","recipient":recipient,
                                "message":"Notification backlog overflow; inspect the local journal"})
    saved["outbox"]=pending
    return saved,events

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,*args,**kwargs):
        return None

def telegram(token_file,chat_id,event):
    token=token_file.read_text(encoding="ascii").strip()
    if not re.fullmatch(r"\d+:[A-Za-z0-9_-]{20,}",token) or not re.fullmatch(r"-?\d+",chat_id):
        raise ValueError("Invalid Telegram alert configuration")
    payload=json.dumps({"chat_id":chat_id,"text":f"MellTok {event['level']}: {event['message']}\n#{event['id']}",
                        "disable_web_page_preview":True}).encode()
    opener=urllib.request.build_opener(urllib.request.ProxyHandler({}),NoRedirect())
    request=urllib.request.Request("https://api.telegram.org/bot"+token+"/sendMessage",
                                   data=payload,headers={"Content-Type":"application/json"})
    with opener.open(request,timeout=8) as response:
        if not json.loads(response.read(65536)).get("ok"):
            raise ValueError("Telegram delivery rejected")

def flush(state,path,send,recipient=None):
    # Persist before/after each delivery. A response lost after Telegram accepted
    # may produce a retry; the stable event id makes duplicates identifiable.
    eligible=[e for e in state["outbox"] if e.get("recipient")==recipient]
    if len(eligible)!=len(state["outbox"]):
        print("Unmatched notification recipients held for review.",file=sys.stderr)
    for event in eligible[:5]:
        try:
            send(event)
        except Exception:
            print("Notification delivery failed; retained for retry.",file=sys.stderr)
            return
        state["outbox"].remove(event)
        b.atomic_json(path,state)

def tick(args):
    folder=b.private_dir(args.state_dir,create=True)
    backup_state=args.backup_state.resolve()
    path=folder/"monitor.json"
    enabled=bool(args.telegram_token_file and args.telegram_chat_id)
    b.require(bool(args.telegram_token_file)==bool(args.telegram_chat_id),"Set both Telegram options or neither")
    with b.lock(folder):
        previous=json.loads(path.read_text(encoding="utf8")) if path.exists() else {}
        try:
            project=b.Project(args.project,args.env_file,args.compose_file or
                              [b.ROOT/"docker-compose.cloud.yml",b.ROOT/"docker-compose.cloud-budget.yml"])
            issues,unknown,counters,metrics=collect(project,previous,backup_state,args.reserve_bytes,
                   args.archive_dir,args.expect_service,args.queue_limit,args.queue_hours,args.require_integrity)
        except (OSError,ValueError,KeyError,subprocess.SubprocessError):
            issues={"collector":alarm("critical","Docker monitor cannot access expected project")}
            unknown=set(previous.get("active",{}))-{"collector"}
            counters,metrics={},{}
        recipient=hashlib.sha256(f"{args.project}:telegram:{args.telegram_chat_id}".encode()).hexdigest() if enabled else None
        state,events=transition(previous,issues,unknown,counters,metrics,enabled,recipient)
        b.atomic_json(path,state)
        for event in events:
            print(json.dumps(event,ensure_ascii=True),flush=True)
        if enabled:
            flush(state,path,lambda event:telegram(args.telegram_token_file,args.telegram_chat_id,event),recipient)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--project",required=True)
    parser.add_argument("--env-file",type=Path,required=True)
    parser.add_argument("--compose-file",type=Path,action="append")
    parser.add_argument("--state-dir",type=Path,required=True)
    parser.add_argument("--backup-state",type=Path,required=True)
    parser.add_argument("--archive-dir",type=Path,action="append",default=[])
    parser.add_argument("--expect-service",choices=("telegram-importer","video-search","prometheus","grafana","caddy"),
                        action="append",default=[])
    parser.add_argument("--reserve-bytes",type=int,default=5*GIB)
    parser.add_argument("--queue-limit",type=int,default=10)
    parser.add_argument("--queue-hours",type=float,default=24)
    parser.add_argument("--require-integrity",action="store_true")
    parser.add_argument("--telegram-token-file",type=Path)
    parser.add_argument("--telegram-chat-id")
    args=parser.parse_args()
    b.require(args.reserve_bytes>=0 and args.queue_limit>=1 and args.queue_hours>0,"Invalid monitoring thresholds")
    tick(args)

if __name__=="__main__":
    try:
        main()
    except (OSError,ValueError,KeyError) as error:
        print("Cloud monitor stopped: "+type(error).__name__,file=sys.stderr)
        sys.exit(1)
