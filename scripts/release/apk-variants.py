"""Filter a universal APK without changing any retained payload bytes."""
import hashlib
from pathlib import Path
import re
import shutil
import struct
import sys
import zipfile

ABIS = {"arm64-v8a", "armeabi-v7a", "x86_64"}
SIGNATURE = re.compile(r"META-INF/(?:MANIFEST\.MF|[^/]+\.(?:SF|RSA|DSA|EC)|SIG-[^/]+)", re.I)


def payload(apk):
    entries = {}
    for i in apk.infolist():
        if i.is_dir() or SIGNATURE.fullmatch(i.filename):
            continue
        if i.filename in entries:
            raise ValueError(f"Duplicate APK entry: {i.filename}")
        entries[i.filename] = i
    return entries


def architectures(entries):
    return {name.split("/")[1] for name in entries if name.startswith("lib/")}


def selected(source, abi):
    entries = payload(source)
    if architectures(entries) != ABIS:
        raise ValueError("Input APK must contain exactly the three supported architectures")
    return {n: i for n, i in entries.items() if not n.startswith("lib/") or n.startswith(f"lib/{abi}/")}


def update_manifest(raw, original, version):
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
                    if (raw_index, length, zero, dtype, old) != (0xffffffff, 8, 0, 0x10, original):
                        raise ValueError("Unexpected original version code")
                    matches.append(attr + 16)
        pos += size
    if len(matches) != 1:
        raise ValueError("Expected exactly one versionCode")
    struct.pack_into("<I", data, matches[0], version)
    return data


def make(source, output, abi, codes=None):
    with zipfile.ZipFile(source) as src, zipfile.ZipFile(output, "x") as dst:
        for n, i in selected(src, abi).items():
            info = zipfile.ZipInfo(n, i.date_time)
            info.compress_type = i.compress_type
            info.external_attr = i.external_attr
            if codes is not None and n == "AndroidManifest.xml":
                dst.writestr(info, update_manifest(src.read(i), *codes))
            else:
                with src.open(i) as f, dst.open(info, "w") as out:
                    shutil.copyfileobj(f, out, 1024 * 1024)


def check(source, output, abi, codes=None):
    with zipfile.ZipFile(source) as src, zipfile.ZipFile(output) as dst:
        expected = selected(src, abi)
        actual = payload(dst)
        if actual.keys() != expected.keys() or architectures(actual) != {abi}:
            raise ValueError(f"Wrong payload for {abi}")
        for n in expected:
            if codes is not None and n == "AndroidManifest.xml":
                if dst.read(n) != update_manifest(src.read(n), *codes):
                    raise ValueError("Unexpected variant manifest")
                continue
            with src.open(n) as a, dst.open(n) as b:
                if hashlib.file_digest(a, "sha256").digest() != hashlib.file_digest(b, "sha256").digest():
                    raise ValueError(f"Changed payload: {n}")


if __name__ == "__main__":
    operation, input_path, output_path, architecture, *bounds = sys.argv[1:]
    codes = tuple(map(int, bounds)) if bounds else None
    if codes is not None and (len(codes) != 2 or not 1300 <= codes[0] < codes[1] <= 2100000000):
        raise ValueError("Invalid APK manifest version codes")
    if operation not in {"make", "check"} or architecture not in ABIS:
        raise SystemExit("Usage: apk-variants.py make|check input.apk output.apk ABI")
    (make if operation == "make" else check)(Path(input_path), Path(output_path), architecture, codes)
