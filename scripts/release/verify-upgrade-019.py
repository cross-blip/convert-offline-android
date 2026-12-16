"""Test a signed upgrade without clearing app data, then save two offline conversions."""
import sys
import tempfile
from pathlib import Path

from native_018_ui import PACKAGE, adb, click, expect, start, save, search, source
from native_019_sdk_size import TARGETS, verify_pe
from android_webview import wait_for_offline


def version(code):
    state = adb("shell", "dumpsys", "package", PACKAGE)
    assert f"versionCode={code} " in state, f"Expected version code {code}"


def confirm_simple_mode():
    click("^More options$")
    expect("^Show conversion engines$")
    adb("shell", "input", "keyevent", "BACK")


def main(baseline, candidate):
    wait_for_offline()
    assert adb("shell", "settings", "get", "global", "airplane_mode_on") == "1"
    adb("install", "--no-incremental", baseline, timeout=120)
    version(1803)
    start()
    click("^More options$")
    click("^Show conversion engines$")
    click("^More options$")
    expect("^Hide conversion engines$")
    adb("shell", "input", "keyevent", "BACK")
    adb("shell", "am", "force-stop", PACKAGE)
    print(adb("install", "-r", "--no-incremental", candidate, timeout=120))
    version(1903)
    start()
    click("^More options$")
    expect("^Hide conversion engines$")
    print("Signed 1803 → 1903 in-place upgrade preserved advanced conversion settings")
    click("^Hide conversion engines$")
    confirm_simple_mode()
    with tempfile.TemporaryDirectory() as path:
        folder = Path(path)
        for arch, label, machine in TARGETS:
            probe = folder / ("release-" + arch + ".c")
            probe.write_text("#include <windows.h>\nint main(void) { return !GetCurrentProcessId(); }\n")
            start()
            source(probe)
            click("^Choose output format")
            search(label + "%sWindows")
            click(r"^EXE.*" + label + r" Windows Portable Executable")
            save()
            expect("1 file saved", timeout=100)
            paths = adb("shell", "find", "/sdcard/Download", "-iname",
                        "'" + probe.stem + "*.exe'", "-type", "f").splitlines()
            remote, = paths
            local = folder / (probe.stem + ".exe")
            adb("pull", remote, str(local))
            verify_pe(local, machine)
            print("Saved linked PE on Android", label, hex(machine), local.stat().st_size, "bytes")
            adb("shell", "rm", "-f", remote, "/sdcard/Download/" + probe.name)
    start()
    confirm_simple_mode()
    wait_for_offline()


if __name__ == "__main__":
    main(*sys.argv[1:])
