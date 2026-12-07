"""Apply the immutable build inputs selected by the planning job."""
import json
import os
import re
from pathlib import Path

lock = json.loads(os.environ["ENGINE_LOCK"])
for key, size in (("revision", 40), ("layer", 64), ("archive", 64), ("catalog", 64)):
    if not re.fullmatch("[0-9a-f]{%d}" % size, lock[key]):
        raise ValueError(key)
code = int(os.environ["VERSION_CODE"])
if not 13 <= code <= 21000000:
    raise ValueError("Invalid versionCode")
Path("android/native/engine.lock.json").write_text(json.dumps(lock, indent=2) + "\n")
manifest = Path("android/native/AndroidManifest.xml")
xml, count = re.subn(r'android:versionCode="\d+" android:versionName="[^"]+"',
                     f'android:versionCode="{code * 100}" android:versionName="0.{code}"', manifest.read_text())
if count != 1:
    raise ValueError("Cannot set Android version")
manifest.write_text(xml)
