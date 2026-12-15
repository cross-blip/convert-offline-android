"""Test a signed upgrade without clearing app data, then save two offline conversions."""
import sqlite3
import sys
import tempfile
from pathlib import Path

from native_018_ui import PACKAGE, adb, click, expect, save, search, source, start, svgz
from android_webview import wait_for_offline


def version(code):
    state = adb("shell", "dumpsys", "package", PACKAGE)
    assert f"versionCode={code} " in state, f"Expected version code {code}"


def sqlite_case(tmp):
    start()
    path = tmp / "solo.csv"
    path.write_bytes(b'v\r\n""\r\n\r\nx\r\n')
    source(path)
    click("^Choose output format")
    search("sqlite")
    click(r"^DB\s+·\s+SQLite$")
    save()
    expect("1 file saved")
    outputs = adb("shell", "find /storage/emulated/0/Download -iname 'solo*' -type f").splitlines()
    result, = [file for file in outputs if not file.endswith(".csv")]
    adb("pull", result, str(tmp / "saved.db"))
    with sqlite3.connect(tmp / "saved.db") as db:
        assert db.execute("SELECT v FROM solo ORDER BY rowid").fetchall() == [("",), (None,), ("x",)]
    print("DocumentsUI SQLite single-column empty, NULL and text rows preserved")


def main(baseline, candidate):
    wait_for_offline()
    assert adb("shell", "settings", "get", "global", "airplane_mode_on") == "1"
    adb("install", "--no-incremental", baseline, timeout=120)
    version(1703)
    start()
    click("^More options$")
    click("^Show conversion engines$")
    click("^More options$")
    expect("^Hide conversion engines$")
    adb("shell", "input", "keyevent", "BACK")
    adb("shell", "am", "force-stop", PACKAGE)
    print(adb("install", "-r", "--no-incremental", candidate, timeout=120))
    version(1803)
    start()
    click("^More options$")
    expect("^Hide conversion engines$")
    print("Signed 1703 → 1803 in-place upgrade preserved advanced conversion settings")
    click("^Hide conversion engines$")
    with tempfile.TemporaryDirectory() as path:
        svgz(Path(path))
        sqlite_case(Path(path))
    wait_for_offline()


if __name__ == "__main__":
    main(*sys.argv[1:])
