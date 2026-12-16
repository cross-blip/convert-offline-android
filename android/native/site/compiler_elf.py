"""Normalize pinned Clang/LLVM dependencies without relocating ELF tables."""
import argparse
import json
import mmap
from pathlib import Path
import shutil
import struct
import subprocess
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

from termux_fetch import download

COMPILER_FILES = {
    "libLLVM.so": ("libllvm", "lib/libLLVM.so"),
    "libclang-cpp.so": ("clang", "lib/libclang-cpp.so"),
    "libconvert_clang.so": ("clang", "bin/clang"),
    "libconvert_link.so": ("lld", "bin/lld"),
}
SYSTEM_LIBS = {"libc.so", "libdl.so", "libm.so", "libz.so"}


def normalize(path, dependencies):
    with path.open("r+b") as stream, mmap.mmap(stream.fileno(), 0) as elf:
        if elf[:4] != b"\x7fELF" or elf[4] not in (1, 2) or elf[5] != 1:
            raise ValueError(f"Unsupported ELF: {path}")
        wide = elf[4] == 2
        section = struct.Struct("<IIQQQQIIQQ" if wide else "<IIIIIIIIII")
        dynamic = struct.Struct("<QQ" if wide else "<II")
        sym_entry = 24 if wide else 16
        sec_start = struct.unpack_from("<Q" if wide else "<I", elf, 40 if wide else 32)[0]
        sec_size, sec_count = struct.unpack_from("<HH", elf, 58 if wide else 46)
        if sec_size != section.size or not sec_count:
            raise ValueError(f"Invalid ELF section table: {path}")
        sections = [section.unpack_from(elf, sec_start + i * sec_size) for i in range(sec_count)]
        dyn = next(s for s in sections if s[1] == 6)
        strings = sections[dyn[6]]
        start, length = strings[4:6]
        dynstr = elf[start:start + length]

        def string(offset):
            return dynstr[offset:dynstr.index(b"\0", offset)].decode("ascii")

        kept, replacements, version_files = [], {}, {}
        offset, length = dyn[4:6]
        for tag, value in dynamic.iter_unpack(elf[offset:offset + length]):
            if not tag:
                break
            if tag in (15, 29):  # DT_RPATH and DT_RUNPATH
                continue
            if tag == 1 and string(value) in dependencies:
                replacements[value] = dependencies[string(value)]
            kept.append((tag, value))

        for section_info in sections:
            if section_info[1] != 0x6FFFFFFE:  # SHT_GNU_verneed
                continue
            if section_info[6] != dyn[6]:
                raise ValueError(f"Unexpected version string table: {path}")
            pos = section_info[4]
            end = pos + section_info[5]
            while pos < end:
                _, _, filename, _, following = struct.unpack_from("<HHIII", elf, pos)
                if string(filename) in dependencies:
                    version_files[filename] = dependencies[string(filename)]
                if not following:
                    break
                pos += following
        replacements.update(version_files)
        spans = {}
        for index, replacement in replacements.items():
            old_size = len(string(index))
            raw = replacement.encode("ascii")
            if len(raw) > old_size:
                raise ValueError(f"Dependency name cannot fit: {path}: {replacement}")
            spans[index] = raw.ljust(old_size, b"\0")

        symbols = next(s for s in sections if s[1] == 11)
        if symbols[6] != dyn[6]:
            raise ValueError(f"Unexpected symbol string table: {path}")
        for pos in range(symbols[4], symbols[4] + symbols[5], sym_entry):
            name = struct.unpack_from("<I", elf, pos)[0]
            end = dynstr.index(b"\0", name)
            if any(name < at + len(raw) and at <= end for at, raw in spans.items()):
                raise ValueError(f"Dependency aliases a symbol name: {path}")
        for at, raw in spans.items():
            elf[start + at:start + at + len(raw)] = raw
        table = b"".join(dynamic.pack(*entry) for entry in kept)
        elf[offset:offset + length] = table.ljust(length, b"\0")


def unpack_locked(package, arch, cache):
    locks = json.loads(Path(__file__).with_name("packages.lock.json").read_text())[arch]
    archive = download(locks[package], cache)
    root = cache / package
    subprocess.run(["dpkg-deb", "-x", archive, root], check=True)
    return root / "data/data/com.termux/files/usr"


def package_headers(destination, cache):
    # Use a canonical ABI so split APKs package identical compiler headers.
    root = unpack_locked("clang", "x86_64", cache) / "lib/clang/21/include"
    if not (root / "stddef.h").is_file():
        raise ValueError("Missing locked Clang 21 headers")
    temporary = destination.with_suffix(".part")
    with ZipFile(temporary, "w", ZIP_DEFLATED) as bundle:
        for path in sorted(root.rglob("*")):
            if path.is_file():
                name = "resource/include/" + path.relative_to(root).as_posix()
                bundle.writestr(ZipInfo(name), path.read_bytes(), compress_type=ZIP_DEFLATED)
    temporary.replace(destination)


def install_locked(libraries, arch, cache):
    roots = {package: unpack_locked(package, arch, cache) for package in sorted({package for package, _ in COMPILER_FILES.values()})}
    for target, (package, original) in COMPILER_FILES.items():
        source = roots[package] / original
        dest = libraries / target
        shutil.copyfile(source, dest)
        dest.chmod(0o755)
        imports = subprocess.check_output(["patchelf", "--print-needed", dest], text=True).splitlines()
        names = {name: name.split(".so")[0] + ".so" for name in imports}
        for resolved in names.values():
            if resolved not in SYSTEM_LIBS and not (libraries / resolved).is_file():
                raise ValueError(f"Missing {resolved} for {target}")
        normalize(dest, {old: new for old, new in names.items() if old != new})


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    commands = parser.add_subparsers(dest="command", required=True)
    install = commands.add_parser("install")
    install.add_argument("libraries", type=Path)
    install.add_argument("arch", choices=("arm", "aarch64", "x86_64"))
    install.add_argument("cache", type=Path)
    headers = commands.add_parser("headers")
    headers.add_argument("destination", type=Path)
    headers.add_argument("cache", type=Path)
    args = parser.parse_args()
    if args.command == "install":
        install_locked(args.libraries, args.arch, args.cache)
    else:
        package_headers(args.destination, args.cache)
