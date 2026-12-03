"""Install the site's exact Dart Sass version as an Android AOT runtime/snapshot pair."""
from pathlib import Path
import json
import hashlib
import tarfile
import subprocess
import sys
src=Path(__file__).parent
work=Path(sys.argv[1]);engine=Path(sys.argv[2])
lock=json.loads((src/"dartsass.lock.json").read_text())
work.mkdir(exist_ok=True,parents=True)
for abi in sys.argv[3:] or list(lock):
    item=lock[abi];archive=work/("sass-"+abi+".tgz")
    if not archive.exists():subprocess.run(["curl","-fsSL","--retry","2",item["url"],"-o",archive],check=True)
    if hashlib.sha256(archive.read_bytes()).hexdigest()!=item["sha256"]:raise ValueError(abi)
    with tarfile.open(archive) as t:
        for name,out in {"dart":engine/"lib"/abi/"libconvert_dartsass.so","sass.snapshot":engine/"lib"/abi/"libsass_snapshot.so",
                         "LICENSE":engine/"notices/Dart-Sass-LICENSE"}.items():
            out.write_bytes(t.extractfile("package/dart-sass/src/"+name).read())
            if name!="LICENSE":out.chmod(0o755)
