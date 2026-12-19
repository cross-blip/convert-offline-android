"""Collect native image delegates and libraries required by the full ImageMagick build."""
import concurrent.futures
import json
from pathlib import Path
import os
import re
import shutil
import subprocess
import sys
import tarfile
from termux_fetch import library_name, download, verify

work,engine=map(lambda p:Path(p).resolve(),sys.argv[1:3]);abi=sys.argv[3]
arch={"armeabi-v7a":"arm","arm64-v8a":"aarch64","x86_64":"x86_64"}[abi]
dst=engine/"lib"/abi;dst.mkdir(parents=True,exist_ok=True)
cache=work/"images"/arch;cache.mkdir(parents=True,exist_ok=True)
packages=json.loads(Path(__file__).with_name("image-packages.lock.json").read_text())[arch]
def gather(entry):
    name,info=entry
    base=cache/Path(info["path"]).stem;base.mkdir(exist_ok=True)
    if (base/"ready").exists():return base
    old=work/"extra"/arch/Path(info["path"]).name
    file=old if old.exists() else download(info,cache)
    verify(file,info["sha256"])
    with subprocess.Popen(["dpkg-deb","--fsys-tarfile",file],stdout=subprocess.PIPE) as proc:
        with tarfile.open(fileobj=proc.stdout,mode="r|") as t:
            for m in t:
                rel=Path(m.name)
                if ".." in rel.parts:continue
                lib=re.search(r"/usr/lib/([^/]+\.so(?:\.[\w.]+)?)$",m.name)
                exe=m.name.endswith("/usr/bin/magick")
                license=("/usr/share/doc/"+name+"/") in m.name and rel.name.lower().startswith(("license","copyright","copying","notice"))
                if lib or exe:
                    out=base/rel.name
                    if m.isfile():
                        with t.extractfile(m) as source,out.open("wb") as dest:shutil.copyfileobj(source,dest)
                    elif m.issym() and not out.exists():
                        if not out.is_symlink():out.symlink_to(Path(m.linkname).name)
                elif license and m.isfile() and arch=="aarch64":
                    (engine/"notices"/(name+"-"+rel.name)).write_bytes(t.extractfile(m).read())
        if proc.wait()!=0:raise RuntimeError("Package extraction failed")
    (base/"ready").touch();return base
with concurrent.futures.ThreadPoolExecutor(6) as pool:roots=list(pool.map(gather,packages.items()))
available={f.name:f for base in roots for f in base.glob("*.so*") if f.is_file()}
syslibs={"libc.so","libm.so","libandroid.so","libdl.so","liblog.so","libz.so","libOpenSLES.so","libaaudio.so"}
seen=set()
def install(src,name,shared):
    if name in seen:return
    seen.add(name);target=dst/name;out=target.with_suffix(".partial")
    shutil.copyfile(src,out);out.chmod(0o755)
    def patch(*args):return subprocess.check_output(["patchelf",*args,str(out)],text=True).strip()
    if shared:patch("--set-soname",name)
    for needed in patch("--print-needed").splitlines():
        if needed in syslibs:continue
        if needed=="libz.so.1":patch("--replace-needed",needed,"libz.so");continue
        normalized=library_name(needed)
        if normalized!=needed:patch("--replace-needed",needed,normalized)
        if normalized=="libc++_shared.so" and (dst/normalized).is_file():continue
        if needed in available:install(available[needed],normalized,True)
        elif not (dst/normalized).is_file():raise ValueError("Missing "+needed+" required by "+name)
    patch("--remove-rpath");out.replace(target)
install(next(root/"magick" for root in roots if (root/"magick").is_file()),"libconvert_imagefull.so",False)
print(abi,"installed",len(seen),"ELF files")
