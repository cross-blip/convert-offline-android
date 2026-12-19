"""Install only the native commands and ELF dependencies used by the Android converter."""
import concurrent.futures
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import zipfile
from termux_fetch import library_name, download
from compiler_elf import COMPILER_FILES, normalize

src=Path(__file__).resolve().parent
work=Path(sys.argv[1]).resolve()
engine=Path(sys.argv[2]).resolve()
arch=sys.argv[3]
abi={"arm":"armeabi-v7a","aarch64":"arm64-v8a","x86_64":"x86_64"}[arch]
cache=work/arch
cache.mkdir(parents=True,exist_ok=True)
lib=engine/"lib"/abi
assets=engine/"site-assets"
assets.mkdir(exist_ok=True)
lock=json.loads((src/"packages.lock.json").read_text())[arch]
def unpack(entry):
    name,item=entry
    filename=download(item,cache)
    base=cache/name
    ready=base/"ready"
    if not ready.is_file() or ready.read_text() != item["sha256"]:
        if base.exists():
            shutil.rmtree(base)
        base.mkdir()
        subprocess.run(["dpkg-deb","-x",filename,base],check=True)
        ready.write_text(item["sha256"])
    return name,base/"data/data/com.termux/files/usr"
with concurrent.futures.ThreadPoolExecutor(6) as pool:
    roots=dict(pool.map(unpack,lock.items()))
available={}
for base in roots.values():
    for file in (base/"lib").rglob("*.so*"):
        if file.is_file() and ".so" in file.name:available[file.name]=file
tools={"zstd":("zstd","zstd"),"clang":("clang","clang"),"link":("lld","lld"),"wat2wasm":("wabt","wat2wasm"),"wasm2wat":("wabt","wasm2wat"),"wasi":("wasmtime","wasmtime"),
       "woffenc":("woff2","woff2_compress"),"woffdec":("woff2","woff2_decompress"),"sass":("sassc","sassc"),
       "speech":("espeak","espeak-ng")}
if "7zip" in roots:
    cand=next((p.name for p in (roots["7zip"]/"bin").glob("7z*") if p.is_file()),None)
    if cand:tools["sevenzip"]=("7zip",cand)
system={"libc.so","libdl.so","liblog.so","libm.so","libandroid.so","libz.so","libstdc++.so","libOpenSLES.so","libaaudio.so"}
installed=set()
def install(file,dest,islib):
    if dest in installed:return
    installed.add(dest)
    path=lib/dest
    shutil.copyfile(file,path);path.chmod(0o755)
    def patch(*args):
        return subprocess.check_output(["patchelf",*args,str(path)],text=True).strip()
    preserve_layout = dest in COMPILER_FILES
    aliases = {}
    if islib:
        if preserve_layout:
            if patch("--print-soname") != dest:
                raise ValueError(f"Unexpected compiler SONAME: {dest}")
        else:
            patch("--set-soname",dest)
    def replace(needed, name):
        if needed != name:
            if preserve_layout:
                aliases[needed] = name
            else:
                patch("--replace-needed", needed, name)
    for needed in patch("--print-needed").splitlines():
        if needed in system:continue
        if needed=="libz.so.1":replace(needed,"libz.so");continue
        provider=available.get(needed)
        name=library_name(needed)
        if provider is None:
            if (lib/name).is_file():
                replace(needed,name)
                continue
            raise ValueError(f"Missing {needed} for {dest}")
        replace(needed,name)
        install(provider,name,True)
    if preserve_layout:
        normalize(path, aliases)
    else:
        patch("--remove-rpath")
for out,(pkg,binary) in tools.items():install(roots[pkg]/"bin"/binary,"libconvert_"+out+".so",False)
for name in ("libfluidsynth.so","libopenmpt.so"):
    install(available[name],name,True)
if arch=="aarch64" or not (assets/"espeak-data.zip").is_file():
    data=next(roots["espeak"].rglob("espeak-ng-data"))
    with zipfile.ZipFile(assets/"espeak-data.zip","w",zipfile.ZIP_DEFLATED) as output:
        for file in sorted(data.rglob("*")):
            if file.is_file():output.write(file,file.relative_to(data.parent))
    for name,base in roots.items():
        for notice in (base/"share/doc"/name).glob("*"):
            if notice.is_file() and notice.name.lower().startswith(("license","copying","copyright","notice")):
                shutil.copyfile(notice,engine/"notices"/(name+"-"+notice.name))
print(abi,len(installed),"installed ELF files")
