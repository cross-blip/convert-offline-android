"""Compare the deployed SDKs and exercise their real offline Windows outputs."""
from hashlib import file_digest
from io import BytesIO
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
from zipfile import ZipFile

from native_018_ui import PACKAGE, adb, click, expect, save, search, source, start
from android_webview import screen, wait_for_offline

ASSETS = "assets/site/"
CACHE = f"/data/user/0/{PACKAGE}/cache/data-v4-"
TARGETS = (
    ("x86_64", "x86-64", 0x8664),
    ("i686", "x86", 0x014C),
    ("aarch64", "ARM64", 0xAA64),
    ("armv7", "ARM", 0x01C4),
)


def archive(apk, name):
    return ZipFile(BytesIO(apk.read(ASSETS + name + ".zip")))


def manifest(z):
    out = {}
    for item in z.infolist():
        assert item.filename not in out, item.filename
        with z.open(item) as stream:
            out[item.filename] = (
                file_digest(stream, "sha256").hexdigest(),
                item.file_size, item.create_system, item.external_attr,
            )
    return out


def check_archives(baseline, candidate):
    with ZipFile(baseline) as old, ZipFile(candidate) as new:
        return compare(old, new)


def compare(old, new):
    names = {f"sdk-{arch}-w64-windows-gnu" for arch, _, _ in TARGETS}
    old_sdk = {ASSETS + n + ".zip" for n in names}
    new_sdk = old_sdk | {ASSETS + "sdk-windows-common.zip"}
    other = {n for n in old.namelist() if n.startswith(ASSETS)} - old_sdk
    assert other == {n for n in new.namelist() if n.startswith(ASSETS)} - new_sdk
    old_libs = {n for n in old.namelist() if n.startswith("lib/")}
    assert old_libs == {n for n in new.namelist() if n.startswith("lib/")}
    for n in old_libs:
        with old.open(n) as before, new.open(n) as after:
            assert file_digest(before, "sha256").digest() == file_digest(after, "sha256").digest(), n
    for n in other:
        assert (old.getinfo(n).CRC, old.getinfo(n).file_size) == (new.getinfo(n).CRC, new.getinfo(n).file_size), n
    with archive(new, "sdk-windows-common") as shared:
        common = manifest(shared)
    expected = {}
    for n in sorted(names):
        with archive(old, n) as original, archive(new, n) as patch:
            want, overlay = manifest(original), manifest(patch)
            assert not (common.keys() & overlay.keys()), n
            assert want == common | overlay, n
        expected[n] = want
        print(n, len(want), "entries,", sum(v[1] for v in want.values()), "expanded bytes")
    print("Common entries", len(common), "; stored SDK bytes",
          sum(old.getinfo(n).compress_size for n in old_sdk), "->",
          sum(new.getinfo(n).compress_size for n in new_sdk))
    return expected


def verify_cache(sdk, want):
    remote = CACHE + sdk
    rows = adb("shell", f"cd '{remote}' && test -f .ready && find . -type f ! -name .ready -exec sha256sum {{}} +", timeout=90)
    actual = {}
    for row in rows.splitlines():
        digest, path = row.split(maxsplit=1)
        assert path.startswith("./"), row
        actual[path[2:]] = digest
    assert actual == {name: meta[0] for name, meta in want.items()}, sdk
    print(sdk, "Android cache matches", len(actual), "file SHA-256 values",
          adb("shell", "du", "-sk", remote).split()[0], "allocated KiB")


def compile_target(path, label, machine, folder):
    start()
    source(path)
    click("^Choose output format")
    search("portable")
    click(r"^EXE.*" + label + r" Windows Portable Executable")
    save()
    expect("1 file saved|Conversion or save failed", timeout=100)
    matches = adb("shell", "find", "/sdcard/Download", "-iname", f"'{path.stem}*.exe'", "-type", "f").splitlines()
    if not matches:
        click("^Conversion log$")
        messages = [n.get("text", "") for n in screen().iter("node")]
        print("Compiler output:", [m for m in messages if "\n" in m][:2])
        raise AssertionError("No Android PE output for " + label)
    assert len(matches) == 1, matches
    output = folder / (path.stem + ".exe")
    adb("pull", matches[0], str(output))
    verify_pe(output, machine)
    print("Saved linked PE on Android", label, hex(machine), output.stat().st_size, "bytes")
    adb("shell", "rm", "-f", matches[0], "/sdcard/Download/" + path.name)


def verify_pe(output, machine):
    raw = output.read_bytes()
    assert raw[:2] == b"MZ"
    pe, = struct.unpack_from("<I", raw, 0x3C)
    assert raw[pe:pe+4] == b"PE\0\0"
    assert struct.unpack_from("<H", raw, pe+4)[0] == machine
    assert b"GetCurrentProcessId" in raw


def host_compile(candidate):
    with tempfile.TemporaryDirectory() as work, ZipFile(candidate) as apk:
        root = Path(work)
        for arch, label, machine in TARGETS:
            triple = f"{arch}-w64-windows-gnu"
            sdk = root / arch
            for name in ("sdk-windows-common", f"sdk-{triple}"):
                with archive(apk, name) as bundle:
                    bundle.extractall(sdk)
            source = sdk / "demo.c"
            source.write_text("#include <windows.h>\nvoid sdk_entry(void) { ExitProcess(!GetCurrentProcessId()); }\n")
            obj, exe = sdk / "demo.obj", sdk / "demo.exe"
            subprocess.run(["clang-18", "--target=" + triple, "--sysroot=" + str(sdk / "sysroot"),
                            "-isystem", str(sdk / "sysroot/include"), "-O2", "-c", source, "-o", obj], check=True)
            subprocess.run(["lld-link-18", "/entry:sdk_entry", "/subsystem:console", "/nodefaultlib",
                            "/out:" + str(exe), obj, sdk / "sysroot/lib/libkernel32.a"], check=True)
            verify_pe(exe, machine)
            print("Host linked PE with SDK from smaller APK", label, hex(machine), exe.stat().st_size, "bytes")


if __name__ == "__main__":
    if sys.argv[1] == "archives":
        check_archives(*sys.argv[2:])
    elif sys.argv[1] == "host":
        host_compile(sys.argv[2])
    else:
        expected = check_archives(*sys.argv[1:])
        wait_for_offline()
        with tempfile.TemporaryDirectory() as work:
            folder = Path(work)
            for arch, label, machine in TARGETS:
                code = folder / (arch + ".c")
                code.write_text("#include <windows.h>\nint main(void) { return !GetCurrentProcessId(); }\n")
                try:
                    compile_target(code, label, machine, folder)
                finally:
                    sdk = f"sdk-{arch}-w64-windows-gnu"
                    verify_cache(sdk, expected[sdk])
                    adb("shell", "rm", "-f", "/sdcard/Download/" + code.name)
            linux = folder / "linux-probe.c"
            linux.write_text("#include <stdio.h>\nint main(void) { return puts(\"offline ELF\") < 0; }\n")
            start()
            source(linux)
            click("^Choose output format")
            search("x86-64")
            click(r"^ELF.*x86-64 Linux Executable")
            save()
            expect("1 file saved", timeout=100)
            items = adb("shell", "find", "/sdcard/Download", "-iname", "'linux-probe*.elf'", "-type", "f").splitlines()
            assert len(items) == 1, items
            saved_elf = folder / "probe.elf"
            adb("pull", items[0], str(saved_elf))
            raw = saved_elf.read_bytes()
            assert raw[:6] == bytes.fromhex("7f454c460201") and struct.unpack_from("<H", raw, 18)[0] == 62
            print("Saved offline Linux x86-64 ELF", len(raw), "bytes")
            adb("shell", "rm", "-f", items[0], "/sdcard/Download/" + linux.name)
        wait_for_offline()
