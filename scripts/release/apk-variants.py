"""Filter a universal APK without changing any retained payload bytes."""
import hashlib
from pathlib import Path
import re
import shutil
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


def make(source, output, abi):
    with zipfile.ZipFile(source) as src, zipfile.ZipFile(output, "x") as dst:
        for n, i in selected(src, abi).items():
            info = zipfile.ZipInfo(n, i.date_time)
            info.compress_type = i.compress_type
            info.external_attr = i.external_attr
            with src.open(i) as f, dst.open(info, "w") as out:
                shutil.copyfileobj(f, out, 1024 * 1024)


def check(source, output, abi):
    with zipfile.ZipFile(source) as src, zipfile.ZipFile(output) as dst:
        expected = selected(src, abi)
        actual = payload(dst)
        if actual.keys() != expected.keys() or architectures(actual) != {abi}:
            raise ValueError(f"Wrong payload for {abi}")
        for n in expected:
            with src.open(n) as a, dst.open(n) as b:
                if hashlib.file_digest(a, "sha256").digest() != hashlib.file_digest(b, "sha256").digest():
                    raise ValueError(f"Changed payload: {n}")


if __name__ == "__main__":
    operation, input_path, output_path, architecture = sys.argv[1:]
    if operation not in {"make", "check"} or architecture not in ABIS:
        raise SystemExit("Usage: apk-variants.py make|check input.apk output.apk ABI")
    (make if operation == "make" else check)(Path(input_path), Path(output_path), architecture)
