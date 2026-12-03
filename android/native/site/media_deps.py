"""Install pinned Android headers and shared codec libraries for the FFmpeg configure step."""
import concurrent.futures
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tarfile

work,prefix=map(lambda v:Path(v).resolve(),sys.argv[1:3])
arch,abi=sys.argv[3:5]
cache=work/"media-packages"/arch
cache.mkdir(parents=True,exist_ok=True)
dst=work/"lib"/abi
dst.mkdir(parents=True,exist_ok=True)
notices=work/"notices"
notices.mkdir(exist_ok=True)
lock=json.loads(Path(__file__).with_name("media-packages.lock.json").read_text())[arch]

def install(item):
    name,record=item
    file=cache/Path(record["path"]).name
    if not file.exists():
        tmp=file.with_suffix(".part")
        subprocess.run(["curl","-fsSL","--retry","3","--max-time","120","https://packages.termux.dev/apt/termux-main/"+record["path"],"-o",tmp],check=True)
        tmp.replace(file)
    if hashlib.sha256(file.read_bytes()).hexdigest()!=record["sha256"]:raise ValueError(name)
    with subprocess.Popen(["dpkg-deb","--fsys-tarfile",file],stdout=subprocess.PIPE) as proc:
        with tarfile.open(fileobj=proc.stdout,mode="r|") as t:
            for entry in t:
                if not entry.isfile() or "/usr/" not in entry.name:continue
                rel=Path(entry.name.split("/usr/",1)[1])
                if ".." in rel.parts or rel.is_absolute():raise ValueError(rel)
                original=t.extractfile(entry) if rel.parts[0] in {"include","lib","share"} else None
                if rel.parts[0]=="include":
                    target=prefix/rel;target.parent.mkdir(exist_ok=True,parents=True)
                    with target.open("wb") as f:shutil.copyfileobj(original,f)
                elif rel.parent==Path("lib/pkgconfig") and rel.suffix==".pc":
                    target=prefix/rel;target.parent.mkdir(exist_ok=True,parents=True)
                    content=original.read().decode().replace("/data/data/com.termux/files/usr",str(prefix))
                    target.write_text(re.sub(r"^(Libs|Requires)\.private:.*$", "", content, flags=re.M).replace("-lpthread", "-lc"))
                elif rel.parent==Path("lib") and re.fullmatch(r"lib[^/]+\.so(?:\.[\d.]+)?",rel.name):
                    libname=rel.name.split(".so")[0]+".so"
                    target=dst/libname;tmp=target.with_suffix(".media-tmp")
                    with tmp.open("wb") as f:shutil.copyfileobj(original,f)
                    tmp.chmod(0o755)
                    subprocess.run(["patchelf","--set-soname",libname,tmp],check=True)
                    for dep in subprocess.check_output(["patchelf","--print-needed",tmp],text=True).splitlines():
                        fixed=dep.split(".so")[0]+".so"
                        if fixed!=dep:subprocess.run(["patchelf","--replace-needed",dep,fixed,tmp],check=True)
                    subprocess.run(["patchelf","--remove-rpath",tmp],check=True)
                    tmp.replace(target)
                    local=prefix/"lib"/libname
                    if not local.exists():local.symlink_to(target)
                elif arch=="aarch64" and rel.parts[:3]==("share","doc",name) and rel.name.lower().startswith(("copyright","license","notice","copying")):
                    (notices/(name+"-"+rel.name)).write_bytes(original.read())
        if proc.wait():raise RuntimeError(name)
with concurrent.futures.ThreadPoolExecutor(5) as pool:list(pool.map(install,lock.items()))
