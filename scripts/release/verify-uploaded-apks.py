"""Compare GitHub's draft release assets to the APKs tested before publishing."""
import json
import os
import sys
from pathlib import Path

root = Path(os.environ["RUNNER_TEMP"])
published = {a["name"]: a for page in json.load(sys.stdin) for a in page}
for line in (root / "tested.sha256").read_text().splitlines():
    digest, name = line.split("  ", 1)
    asset = published[name]
    if asset["digest"] != "sha256:" + digest or asset["size"] != (root / "signed" / name).stat().st_size:
        raise SystemExit(f"Draft asset differs from the tested APK: {name}")
