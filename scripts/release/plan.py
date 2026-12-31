"""Select the next Native version and lock it to one tested upstream build."""
import json
import os
import re
import subprocess
from pathlib import Path
from xml.etree import ElementTree
from upstream import LOCK, resolve
from snapshot import select

manifest = Path("android/native/AndroidManifest.xml")
ns = "{http://schemas.android.com/apk/res/android}"
tag = subprocess.check_output(["gh", "api", "repos/{owner}/{repo}/releases/latest", "--jq", ".tag_name"], text=True).strip()
if not re.fullmatch(r"native-v0\.\d+", tag):
    raise ValueError(f"Unexpected latest release: {tag}")
latest = int(tag.split(".")[-1])
old = json.loads(LOCK.read_text())
lock, pinned = select(os.getenv("GITHUB_EVENT_NAME"), os.getenv("GITHUB_REF"), tag, LOCK, resolve)
paths = ["android/native", "android/res", "android/java/OciLayer.java", "android/java/OutputFile.java",
         "scripts/prepare-engine.sh", ":(exclude,glob)**/README*.md"]
diff = subprocess.run(["git", "diff", "--quiet", tag, "HEAD", "--", *paths])
if diff.returncode not in (0, 1):
    raise SystemExit(diff.returncode)
current_name = ElementTree.parse(manifest).getroot().attrib[ns + "versionName"]
if not re.fullmatch(r"0\.[1-9][0-9]*", current_name):
    raise ValueError(f"Unexpected current Native version: {current_name}")
current = int(current_name[2:])
number = max(latest + 1, current)
# Never reuse a tag if a previous attempt already committed different inputs.
tags = subprocess.check_output(["git", "tag", "--list", "native-v0.*"], text=True).splitlines()
reserved = [int(t.split(".")[-1]) for t in tags if re.fullmatch(r"native-v0\.\d+", t)]
if reserved and max(reserved) >= number:
    top = max(reserved)
    at_head = subprocess.check_output(["git", "tag", "--points-at", "HEAD"], text=True).splitlines()
    number = top if f"native-v0.{top}" in at_head and old == lock else top + 1
if pinned and (number != 22 or current != 21 or 22 in reserved or diff.returncode != 1):
    raise ValueError("Snapshot request is restricted to the untagged Native 0.22 candidate")
with open(os.environ["GITHUB_OUTPUT"], "a") as out:
    print("changed=" + str(bool(diff.returncode or old != lock or latest < 13)).lower(), file=out)
    print("code=" + str(number), file=out)
    print("baseline=" + str(latest), file=out)
    print("lock=" + json.dumps(lock, separators=(",", ":")), file=out)
    print(f"Current release {tag}, candidate 0.{number}, upstream {lock['revision']}")
