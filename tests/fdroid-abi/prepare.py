"""Build test-only APKs from 0.12 for signed private-repo migration tests."""
import argparse
import re
import shutil
import struct
import zipfile
from pathlib import Path

ABIS = {"armeabi-v7a": 1301, "arm64-v8a": 1302, "x86_64": 1303}
SIG = re.compile(r"META-INF/(?:MANIFEST\.MF|[^/]+\.(?:SF|RSA|DSA|EC)|SIG-[^/]+)", re.I)
PKG = "org.offlineconvert.android.nativeapp"


def update_manifest(raw, version):
    data = bytearray(raw)
    def read(fmt, offset):
        return struct.unpack_from("<" + fmt, data, offset)
    kind, pos, size = read("HHI", 0)
    if kind != 3 or size != len(data):
        raise ValueError("Expected Android XML")
    ids = ()
    matches = []
    while pos < len(data):
        kind, hsize, size = read("HHI", pos)
        if hsize < 8 or size < hsize or pos + size > len(data):
            raise ValueError("Bad XML chunk")
        if kind == 0x180:
            ids = read(f"{(size - hsize)//4}I", pos + hsize)
        if kind == 0x102:
            start, attr_size, count = read("HHH", pos + hsize + 8)
            for i in range(count):
                attr = pos + hsize + start + i * attr_size
                if attr_size < 20 or attr + 20 > pos + size:
                    raise ValueError("Bad XML attribute")
                name, = read("I", attr + 4)
                if name < len(ids) and ids[name] == 0x0101021b:
                    raw_index, length, zero, dtype, old = read("IHBBI", attr + 8)
                    if (raw_index, length, zero, dtype, old) != (0xffffffff, 8, 0, 0x10, 12):
                        raise ValueError("Unexpected original version code")
                    matches.append(attr + 16)
        pos += size
    if len(matches) != 1:
        raise ValueError("Expected exactly one versionCode")
    struct.pack_into("<I", data, matches[0], version)
    return data


def prepare(src, dest, code, abi):
    with zipfile.ZipFile(src) as a, zipfile.ZipFile(dest, "x") as b:
        names = [i.filename for i in a.infolist()]
        if len(names) != len(set(names)) or {p.split("/")[1] for p in names if p.startswith("lib/")} != set(ABIS):
            raise ValueError("Wrong source APK")
        for entry in a.infolist():
            p = entry.filename
            if entry.is_dir() or SIG.fullmatch(p) or (abi and p.startswith("lib/") and not p.startswith(f"lib/{abi}/")):
                continue
            new = zipfile.ZipInfo(p, entry.date_time)
            new.compress_type = entry.compress_type
            new.external_attr = entry.external_attr
            if p == "AndroidManifest.xml" and code != 12:
                b.writestr(new, update_manifest(a.read(entry), code))
            else:
                with a.open(entry) as f, b.open(new, "w") as out:
                    shutil.copyfileobj(f, out, 1024 * 1024)


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("source", type=Path)
    p.add_argument("output", type=Path)
    p.add_argument("code", type=int)
    a = p.parse_args()
    if a.code not in {12, 1300, *ABIS.values()}:
        p.error("Unsupported test code")
    prepare(a.source, a.output, a.code, next((abi for abi, code in ABIS.items() if code == a.code), None))
