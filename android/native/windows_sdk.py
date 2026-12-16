"""Coalesce identical, same-path entries in all four Windows SDK ZIPs."""
from contextlib import ExitStack
from copy import copy
from hashlib import file_digest
from pathlib import PurePosixPath
from zipfile import ZIP_DEFLATED, ZipFile

WINDOWS_SDKS = tuple(f"sdk-{arch}-w64-windows-gnu.zip" for arch in ("aarch64", "armv7", "i686", "x86_64"))
COMMON_SDK = "sdk-windows-common.zip"


def index(archive):
    entries = {}
    for entry in archive.infolist():
        path = PurePosixPath(entry.filename)
        if path.is_absolute() or ".." in path.parts or "\\" in entry.filename or entry.filename in entries:
            raise ValueError(f"Invalid or duplicate Windows SDK entry: {entry.filename}")
        entries[entry.filename] = entry
    return entries


def equal_entry(archives, indexes, name):
    entries = [idx[name] for idx in indexes]
    first = entries[0]
    signature = first.file_size, first.CRC, first.create_system, first.external_attr
    if first.is_dir() or not all(
        (entry.file_size, entry.CRC, entry.create_system, entry.external_attr) == signature
        for entry in entries[1:]
    ):
        return False
    hashes = []
    for archive, entry in zip(archives, entries):
        with archive.open(entry) as stream:
            hashes.append(file_digest(stream, "sha256").digest())
    return len(set(hashes)) == 1


def write_zip(path, archive, entries):
    with ZipFile(path, "w", ZIP_DEFLATED) as out:
        for entry in entries:
            out.writestr(copy(entry), archive.read(entry), compresslevel=5)


def compact_windows_sdks(source, destination):
    """Return replacement paths, retaining the full engine SDKs as build inputs."""
    paths = [source / name for name in WINDOWS_SDKS]
    if not all(path.is_file() for path in paths):
        return {}
    destination.mkdir(parents=True, exist_ok=True)
    with ExitStack() as stack:
        archives = [stack.enter_context(ZipFile(path)) for path in paths]
        indexes = [index(archive) for archive in archives]
        shared = set.intersection(*(set(idx) for idx in indexes))
        shared = {name for name in shared if equal_entry(archives, indexes, name)}
        if not shared:
            return {}
        output = {p.name: destination / p.name for p in paths}
        output[COMMON_SDK] = destination / COMMON_SDK
        write_zip(output[COMMON_SDK], archives[0], [indexes[0][name] for name in sorted(shared)])
        for path, archive, entries in zip(paths, archives, indexes):
            write_zip(output[path.name], archive, [entry for name, entry in entries.items() if name not in shared])
    if sum(p.stat().st_size for p in output.values()) >= sum(p.stat().st_size for p in paths):
        return {}
    return output
