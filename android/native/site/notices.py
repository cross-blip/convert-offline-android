"""Collect bundled license documents and preserved legal comments from the compiled source."""
from pathlib import Path
import json
import re
import sys
import tarfile
src=Path(__file__).resolve().parent
work,site,engine=map(lambda f:Path(f).resolve(),sys.argv[1:])
out=engine/"notices";out.mkdir(exist_ok=True)
for pkg,file in [("Static-Hermes",work/"tools/hermes/LICENSE"),("libwebp",work/"tools/image/libwebp-1.5.0/COPYING"),
                 ("libwebp-patents",work/"tools/image/libwebp-1.5.0/PATENTS"),("stb",work/"tools/image/stb_image.h")]:
    content=file.read_text()
    if pkg=="stb":content=content[content.rfind("ALTERNATIVE A - MIT License"):]
    (out/(pkg+"-LICENSE")).write_text(content)
with tarfile.open(site.parent/"upstream-source.tar.gz") as t:
    for item in t:
        rel=Path(*Path(item.name).parts[1:])
        if item.isfile() and (str(rel)=="LICENSE" or any(x in rel.name.lower() for x in ["copyright","license","copying","notice"]) and item.size<300000):
            (out/("Convert-to-it-"+str(rel).replace("/","_"))).write_bytes(t.extractfile(item).read())
for f in (work/"npm/node_modules").rglob("*"):
    if f.is_file() and f.name.lower().startswith(("license","copyright","copying","notice")) and f.stat().st_size<300000:
        name=str(f.relative_to(work/"npm/node_modules")).replace("/","_")
        (out/("npm-"+name)).write_bytes(f.read_bytes())
comments=set()
for f in (work/"gen").glob("*.js"):
    for c in re.findall(r"/\*[\s\S]*?\*/",f.read_text()):
        if any(token in c.lower() for token in ["@license","copyright","spdx-license-identifier"]):comments.add(c)
(out/"Convert-to-it-worker-notices.txt").write_text("\n\n".join(sorted(comments)))
