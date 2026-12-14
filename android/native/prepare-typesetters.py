"""Install pinned Android-native Pandoc, Typst and their shared libraries from Termux."""
import hashlib
import json
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

work = Path(sys.argv[1]).resolve()
abis = sys.argv[2:] or ["arm64-v8a", "x86_64"]
lock = json.loads(Path(__file__).with_name("termux-packages.json").read_text())
downloads = work / "downloads"
downloads.mkdir(parents=True, exist_ok=True)
notices = work / "notices"
notices.mkdir(exist_ok=True)
for abi in abis:
    arch = {"armeabi-v7a":"arm", "arm64-v8a": "aarch64", "x86_64": "x86_64"}[abi]
    target = work / "lib" / abi
    target.mkdir(parents=True, exist_ok=True)
    for package, item in lock[arch].items():
        archive = downloads / Path(item["path"]).name
        if not archive.exists():
            temp = archive.with_suffix(".part")
            origin = "https://packages.termux.dev/apt/termux-main/"
            download = ["curl", "-fsSL", "--retry", "3", "--max-time", "180"]
            try:
                subprocess.run([*download, origin + item["path"], "-o", temp], check=True)
            except subprocess.CalledProcessError:
                if package != "typst" or "typst_0.15.1_" not in item["path"]:
                    raise
                # The rolling pool removed this OpenSSL 3 build. The mirror copy
                # must still pass the original lock checksum below.
                mirror = "https://mirrors.ustc.edu.cn/termux/apt/termux-main/"
                subprocess.run([*download, mirror + item["path"], "-o", temp], check=True)
            if hashlib.sha256(temp.read_bytes()).hexdigest() != item["sha256"]:
                raise ValueError(f"Checksum mismatch for {package}")
            temp.replace(archive)
        if hashlib.sha256(archive.read_bytes()).hexdigest() != item["sha256"]:
            raise ValueError(f"Checksum mismatch for {package}")
        with tempfile.TemporaryDirectory(dir=downloads) as temp:
            subprocess.run(["dpkg-deb", "-x", archive, temp], check=True)
            prefix = Path(temp) / "data/data/com.termux/files/usr"
            if package in ("pandoc", "typst"):
                dest = target / f"libconvert_{package}.so"
                # Replace atomically, including on builds with hard-linked cached outputs.
                shutil.copyfile(prefix / "bin" / package, dest.with_suffix(".tmp"))
                dest.with_suffix(".tmp").chmod(0o755)
                dest.with_suffix(".tmp").replace(dest)
            if package == "openssl3":
                # The compatibility package ships only the versioned libraries.
                for stem in ("libssl", "libcrypto"):
                    shutil.copyfile(prefix / "lib" / f"{stem}.so.3", target / f"{stem}.so")
            for library in (prefix / "lib").glob("lib*.so"):
                if library.name in ("libgmpxx.so", "libssl3.so", "libapps.so", "liblua++5.4.so", "libcharset.so"): continue
                shutil.copyfile(library, target / library.name)
            for license in (prefix / "share/doc" / package).glob("*"):
                if license.is_file() and license.name.lower().startswith(("license", "copying", "copyright", "notice")):
                    shutil.copyfile(license, notices / (package + "-" + license.name))
    # Android's package installer extracts only lib*.so names. Normalize package
    # SONAMEs and use the platform's NDK libz; do not depend on a Termux installation.
    renamed = {"libz.so.1": "libz.so", "libssl.so.3": "libssl.so",
               "libcrypto.so.3": "libcrypto.so", "liblua5.4.so.5.4": "liblua5.4.so"}
    files = ["libconvert_pandoc.so", "libconvert_typst.so", "libssl.so", "libcrypto.so",
             "liblua5.4.so", "libffi.so", "libiconv.so", "libgmp.so",
             "libandroid-posix-semaphore.so", "libandroid-utimes.so"]
    if abi == "armeabi-v7a":
        files.remove("libconvert_pandoc.so")
        subprocess.run([sys.executable, Path(__file__).parent / "site/pandoc-armhf.py", work], check=True)
    for name in files:
        library = target / name
        needed = subprocess.check_output(["patchelf", "--print-needed", library], text=True).splitlines()
        args = ["patchelf", "--page-size", "16384", "--set-rpath", "$ORIGIN"]
        for old in needed:
            if old in renamed:
                args += ["--replace-needed", old, renamed[old]]
        if name in renamed.values():
            args += ["--set-soname", name]
        subprocess.run([*args, library], check=True)
