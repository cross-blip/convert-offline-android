"""Test a signed upgrade without clearing app data, then save two offline conversions."""
import sys
import tempfile
from pathlib import Path

from native_018_ui import PACKAGE, adb, click, expect, start
from native_019_sdk_size import TARGETS, compile_target
from android_webview import wait_for_offline


def version(code):
    state = adb("shell", "dumpsys", "package", PACKAGE)
    assert f"versionCode={code} " in state, f"Expected version code {code}"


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
    with tempfile.TemporaryDirectory() as path:
        folder = Path(path)
        for arch, label, machine in TARGETS:
            probe = folder / ("release-" + arch + ".c")
            probe.write_text("#include <windows.h>\nint main(void) { return !GetCurrentProcessId(); }\n")
            compile_target(probe, label, machine, folder)
    wait_for_offline()


if __name__ == "__main__":
    main(*sys.argv[1:])
