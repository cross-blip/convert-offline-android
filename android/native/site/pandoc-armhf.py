"""Install the native ARM hard-float Pandoc and its matching userspace libraries."""
import hashlib
import json
from pathlib import Path
import struct
import shutil
import subprocess
import sys
import tempfile
import zipfile

engine = Path(sys.argv[1]).resolve()
dest = engine / "lib/armeabi-v7a"
assets = engine / "site-assets"
notices = engine / "notices"
for path in (dest, assets, notices):
    path.mkdir(parents=True, exist_ok=True)
packages = json.loads(Path(__file__).with_name("pandoc-armhf.lock.json").read_text())
# The rolling Debian pool no longer keeps these pinned ARMhf packages.
# Debian Snapshot serves the same bytes, verified by the lock's SHA-256 below.
snapshot_sources = {
    "pool/main/g/gmp/libgmp10_6.3.0+dfsg-5+b2_armhf.deb":
        "https://snapshot.debian.org/file/89390407985300733bf92de00786369004c0f362",
    "pool/main/g/glibc/libc6_2.43-8_armhf.deb":
        "https://snapshot.debian.org/file/4ae36fd571bfe2773d5b7f1144acbabd9c75a7b9",
    "pool/main/libf/libffi/libffi8_3.8.2-1_armhf.deb":
        "https://snapshot.debian.org/file/be90449f0e2e749a1f5a235904e1bc0383c108f4",

    "pool/main/g/gcc-16/libgcc-s1_16.2.0-6_armhf.deb":
        "https://snapshot.debian.org/file/5aaf956e44b7a8c419715dc72ac3dba036568040",
}
with tempfile.TemporaryDirectory() as temp:
    work = Path(temp)
    root = work / "root"
    for name, item in packages.items():
        archive = work / (name + ".deb")
        url = snapshot_sources.get(item["path"], "https://deb.debian.org/debian/" + item["path"])
        subprocess.run(["curl", "-fsSL", "--retry", "2", url, "-o", archive], check=True)
        if hashlib.sha256(archive.read_bytes()).hexdigest() != item["sha256"]:
            raise ValueError(f"Wrong checksum for {name}")
        subprocess.run(["dpkg-deb", "-x", archive, root], check=True)
        copyright_file = root / "usr/share/doc" / name / "copyright"
        if copyright_file.is_file():
            shutil.copyfile(copyright_file, notices / ("armhf-" + name + "-copyright"))
        archive.unlink()
    executable = dest / "libconvert_pandoc.so"
    shutil.copyfile(root / "usr/bin/pandoc", executable)
    # Android assigns each app an installation directory. Resolve the interpreter
    # through the private working directory, which links to the immutable APK library.
    with executable.open("r+b") as binary:
        header = binary.read(52)
        if header[:6] != b"\x7fELF\x01\x01":
            raise ValueError("Expected a little-endian 32-bit ELF")
        offset = struct.unpack_from("<I", header, 28)[0]
        stride, count = struct.unpack_from("<HH", header, 42)
        for index in range(count):
            binary.seek(offset + stride * index)
            kind, start, _, _, size = struct.unpack("<IIIII", binary.read(20))
            if kind == 3:
                binary.seek(start)
                expected = b"/lib/ld-linux-armhf.so.3\0"
                if binary.read(size) != expected:
                    raise ValueError("Unexpected Pandoc interpreter")
                binary.seek(start)
                interpreter = b"/proc/self/cwd/.p-ld\0"
                if len(interpreter) > size:
                    raise ValueError("Pandoc interpreter path is too long")
                binary.write(interpreter.ljust(size, b"\0"))
                break
        else:
            raise ValueError("Missing Pandoc interpreter")

    lib = root / "usr/lib/arm-linux-gnueabihf"
    names = ["ld-linux-armhf.so.3", "libc.so.6", "libm.so.6", "libffi.so.8", "libgmp.so.10",
             "liblua5.4.so.0", "libnuma.so.1", "libyaml-0.so.2", "libgcc_s.so.1", "libz.so.1"]
    for name in names:
        target = dest / ("libpandoc_" + name.replace(".", "_") + ".so")
        shutil.copyfile(lib / name, target)
        target.chmod(0o755)
    (dest / "libconvert_pandoc.so").chmod(0o755)
    with zipfile.ZipFile(assets / "pandoc-armhf-data.zip", "w", zipfile.ZIP_DEFLATED) as archive:
        data = root / "usr/share/pandoc/data"
        if not data.is_dir():
            raise FileNotFoundError(data)
        for f in sorted(data.rglob("*")):
            if f.is_file():
                archive.write(f, f.relative_to(data))
