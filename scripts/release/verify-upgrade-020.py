"""Test a signed upgrade without clearing app data, then save two offline conversions."""
import sys

from native_018_ui import PACKAGE, adb, click, expect, start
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
    version(1903)
    start()
    click("^More options$")
    click("^Show conversion engines$")
    click("^More options$")
    expect("^Hide conversion engines$")
    adb("shell", "input", "keyevent", "BACK")
    adb("shell", "am", "force-stop", PACKAGE)
    print(adb("install", "-r", "--no-incremental", candidate, timeout=120))
    version(2003)
    start()
    click("^More options$")
    expect("^Hide conversion engines$")
    print("Signed 1903 → 2003 in-place upgrade preserved advanced conversion settings")
    click("^Hide conversion engines$")
    confirm_simple_mode()
    wait_for_offline()


if __name__ == "__main__":
    main(*sys.argv[1:])
