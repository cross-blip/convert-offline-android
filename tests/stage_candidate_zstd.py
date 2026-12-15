"""Add the locked Termux zstd executable to the local emulator test APK."""
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import zipfile

work = Path(sys.argv[1])
entry = json.loads(Path("android/native/site/packages.lock.json").read_text())["x86_64"]["zstd"]
deb = work / "zstd.deb"
subprocess.run(["curl","-fsSL","--retry","2",
    "https://packages.termux.dev/apt/termux-main/" + entry["path"], "-o", deb], check=True)
if hashlib.sha256(deb.read_bytes()).hexdigest() != entry["sha256"]:
    raise ValueError("Unexpected zstd package checksum")
root = work / "zstd"
subprocess.run(["dpkg-deb","-x",deb,root],check=True)
prefix = root / "data/data/com.termux/files/usr"
with zipfile.ZipFile(work / "x86_64.apk", "a", compression=zipfile.ZIP_DEFLATED) as apk:
    base = "lib/x86_64/"
    names = set(apk.namelist())
    for path, name in [(prefix / "bin/zstd", "libconvert_zstd.so"), (prefix / "lib/libzstd.so.1", "libzstd.so")]:
        if base + name in names:
            continue
        path = path.resolve(strict=True)
        args = ["patchelf", "--remove-rpath"]
        if name == "libzstd.so":
            args.extend(["--set-soname", name])
        for needed in subprocess.check_output(["patchelf","--print-needed",path], text=True).splitlines():
            plain = needed.split(".so")[0] + ".so"
            if plain == needed:
                continue
            if plain not in {"libz.so","libzstd.so"} and base + plain not in names:
                raise ValueError(f"Missing packaged dependency {plain}")
            args.extend(["--replace-needed",needed,plain])
        subprocess.run([*args,path],check=True)
        apk.write(path,base + name)
