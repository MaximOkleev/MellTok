"""Fail-closed CI runner for disposable, real cloud integrity and encrypted recovery."""
import argparse
import json
import math
import os
from pathlib import Path
import re
import secrets
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
GATES = ("cloud-checks","worker","worker-windows","services","web","openapi-client","cloud-rehearsal")
SCENARIOS = (
    ("verify-cloud-integrity","cloud-integrity-",
     ("manualCrash","deleteRollback","deleteCommitted","corruptDenied","receiptRepaired","idempotent","cleanupVerified"),
     (),("seconds",)),
    ("verify-cloud-backup","cloud-backup-",
     ("sourceRemoved","bootedRestoredSite","monitorChecks","deletionReceiptRoundtrip","avatarRoundtrip",
      "nonemptyTargetRejected","damagedArchiveRejected","cleanupVerified"),
     ("videos","ready","pending","encryptedBytes"),("restoreSeconds","totalSeconds")),
)


def schema_version(root):
    migrations = (root/"backend/src/main/resources/db/migration").glob("V*__*.sql")
    versions = [int(m.group(1)) for path in migrations if (m:=re.fullmatch(r"V([0-9]+)__.*[.]sql",path.name))]
    if not versions:
        raise ValueError("Missing supported Flyway schema")
    return str(max(versions))


def result_dirs(root, prefix):
    return {p for p in (root/"build").glob(prefix+"*") if p.is_dir() and not p.is_symlink()}


def checked_result(root, scenario, before, schema):
    _, prefix, flags, counts, durations = scenario
    fresh = result_dirs(root,prefix) - before
    if len(fresh)!=1:
        raise ValueError("Expected exactly one fresh rehearsal result")
    path = next(iter(fresh))/"result.json"
    if not path.is_file() or path.is_symlink() or path.stat().st_size>16384:
        raise ValueError("Missing or invalid rehearsal result")
    evidence=json.loads(path.read_text(encoding="utf8"))
    if not isinstance(evidence,dict) or evidence.get("schema")!=schema:
        raise ValueError("Wrong rehearsal schema")
    clean={"schema":schema}
    for key in flags:
        if evidence.get(key) is not True:
            raise ValueError("Required acceptance evidence missing")
        clean[key]=True
    for key in counts:
        value=evidence.get(key)
        minimum=2 if key=="ready" else 1
        if type(value) is not int or not minimum<=value<=10**12:
            raise ValueError("Invalid fixture count")
        clean[key]=value
    for key in durations:
        value=evidence.get(key)
        if type(value) not in (int,float) or not math.isfinite(value) or not 0<=value<=86400:
            raise ValueError("Invalid rehearsal duration")
        clean[key]=value
    return clean


def write_summary(path, data):
    path.parent.mkdir(parents=True,exist_ok=True)
    if path.is_symlink():
        raise ValueError("Unsafe summary path")
    temp=path.with_name("."+path.name+"-"+secrets.token_hex(8))
    try:
        with temp.open("x",encoding="utf8") as file:
            file.write(json.dumps(data,indent=2,sort_keys=True)+"\n")
        os.replace(temp,path)
    finally:
        temp.unlink(missing_ok=True)


def rehearse(root, output, options, *, gpg="gpg", runner=subprocess.run):
    if output.exists() or output.is_symlink():
        raise ValueError("Use a new rehearsal summary")
    summary={"status":"running","scenarios":{}}
    write_summary(output,summary)
    try:
        schema=schema_version(root)
        for scenario in SCENARIOS:
            name,prefix,*_=scenario
            summary["stage"]=name
            write_summary(output,summary)
            before=result_dirs(root,prefix)
            extra=["--gpg",gpg] if name=="verify-cloud-backup" else []
            runner([sys.executable,"-B",str(root/"scripts"/(name+".py")),*options,*extra],
                   cwd=root,check=True)
            summary["scenarios"][name]=checked_result(root,scenario,before,schema)
            write_summary(output,summary)
        summary.update(status="success",stage="complete")
        write_summary(output,summary)
        return 0
    except Exception as error:
        # Do not publish exception messages, paths, raw logs, media or keys.
        summary.update(status="failed",reason=type(error).__name__)
        write_summary(output,summary)
        print("NO-GO:",summary.get("stage","setup"),type(error).__name__,file=sys.stderr)
        return 1


def release_gate(env):
    failed=[name for name in GATES if env.get("GATE_"+name.upper().replace("-","_"))!="success"]
    if env.get("GATE_CLOUD_EVIDENCE")!="true":
        failed.append("cloud-rehearsal-evidence")
    if failed:
        print("NO-GO; missing or unsuccessful:",", ".join(failed),file=sys.stderr)
        return 1
    print("Release verification passed.")
    return 0


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    sub=parser.add_subparsers(dest="action",required=True)
    run=sub.add_parser("run")
    run.add_argument("--output",type=Path,required=True)
    run.add_argument("--av-database",required=True)
    for name in ("backend-image","web-image","scanner-image","helper-image"):
        run.add_argument("--"+name,required=True)
    run.add_argument("--gpg",default="gpg")
    sub.add_parser("gate")
    args=parser.parse_args()
    if args.action=="gate":
        return release_gate(os.environ)
    options=[]
    for name in ("av-database","backend-image","web-image","scanner-image","helper-image"):
        options.extend(["--"+name,getattr(args,name.replace("-","_"))])
    return rehearse(ROOT,args.output.absolute(),options,gpg=args.gpg)


if __name__=="__main__":
    sys.exit(main())
