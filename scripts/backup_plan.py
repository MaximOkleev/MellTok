"""Read-only preflight for an independent backup. No destination or transfer code."""
import argparse
import json
from pathlib import Path
import recovery


def plan(folder):
    folder = folder.absolute()
    if folder.resolve() != folder or folder.parent != recovery.BACKUPS.resolve():
        raise ValueError("Select a local snapshot under backups")
    names = {recovery.DUMP, recovery.ARCHIVE, "manifest.json"}
    paths = list(folder.iterdir())
    if ({p.name for p in paths} != names or
            any(not p.is_file() or p.resolve() != p for p in paths)):
        raise ValueError("Unexpected content in snapshot")
    recovery.verify(folder)
    meta = json.loads((folder / "manifest.json").read_text(encoding="utf-8-sig"))
    return dict(schema=meta.get("schema"), created=meta.get("utc"),
                sourceBytes=sum(p.stat().st_size for p in paths),
                files=sorted(names), hashesVerified=True, transferred=False,
                pending=["destination", "encryption and recovery keys", "independent restore"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    print(json.dumps(plan(parser.parse_args().folder), indent=2))
