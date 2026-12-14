"""Stage the signed 0.17 release executables for a replacement-library smoke test."""
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PINS = json.loads((ROOT / "android/native/termux-packages.json").read_text())
RELEASE = "https://github.com/cross-blip/convert-offline-android/releases/download/native-v0.17/"
TERMUX = "https://packages.termux.dev/apt/termux-main/"
PACKAGES = {
    "arm64-v8a": ("aarch64", "a0be6094a66ab139a28d3e6d2d01eb6dc89a571ada8b525057b0ca079da65cd0"),
    "armeabi-v7a": ("arm", "f5ceec94d1fac943ae3473328c62fb9bb40b27384bf96f9e89e74b2996d71052"),
    "x86_64": ("x86_64", "250a49eef8ffc39fdb4e0353cad1904833ff281a7577611909c230480a81ac1a"),
}


def fetch(url, digest, dest):
    subprocess.run(["curl", "--proto", "=https", "--proto-redir", "=https",
                    "--retry", "2", "--max-time", "150", "-fsSL", url, "-o", dest], check=True)
    with dest.open("rb") as archive:
        if hashlib.file_digest(archive, "sha256").hexdigest() != digest:
            raise ValueError(f"Checksum mismatch: {url}")


work = Path(sys.argv[1])
with tempfile.TemporaryDirectory() as scratch:
    scratch = Path(scratch)
    for abi, (arch, digest) in PACKAGES.items():
        print(f"Check {abi}", flush=True)
        target = work / "lib" / abi
        target.mkdir(parents=True)
        apk = scratch / f"{abi}.apk"
        fetch(f"{RELEASE}Convert-Offline-Native-0.17-{abi}.apk", digest, apk)
        needed = set()
        with zipfile.ZipFile(apk) as archive:
            for entry in archive.namelist():
                if not entry.startswith(f"lib/{abi}/"):
                    continue
                name = Path(entry).name
                if name.startswith("libconvert_") and name not in {"libconvert_pandoc.so", "libconvert_typst.so"}:
                    continue
                with archive.open(entry) as src, (target / name).open("wb") as dst:
                    shutil.copyfileobj(src, dst)
        apk.unlink()
        for tool in ("typst", "pandoc"):
            elf = target / f"libconvert_{tool}.so"
            needed.update(subprocess.check_output(["patchelf", "--print-needed", elf], text=True).splitlines())
        if not {"libssl.so", "libcrypto.so"}.issubset(needed):
            raise ValueError(f"No OpenSSL consumer in the {abi} baseline")
        pin = PINS[arch]["openssl3"]
        deb = scratch / f"{arch}.deb"
        fetch(TERMUX + pin["path"], pin["sha256"], deb)
        extracted = scratch / arch
        subprocess.run(["dpkg-deb", "-x", deb, extracted], check=True)
        for name in ("libssl.so", "libcrypto.so"):
            lib = target / name
            shutil.copyfile(extracted / "data/data/com.termux/files/usr/lib" / f"{name}.3", lib)
            args = ["patchelf", "--page-size", "16384", "--set-rpath", "$ORIGIN", "--set-soname", name]
            if name == "libssl.so":
                args += ["--replace-needed", "libcrypto.so.3", "libcrypto.so"]
            subprocess.run([*args, lib], check=True)
