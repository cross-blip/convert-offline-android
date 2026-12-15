"""Offline, combined candidate smoke test with Android's own file picker."""
import base64
import io
import math
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import tempfile
import time
import wave
from xml.etree import ElementTree

import android_native
from android_webview import adb, screen, tap, downloads, wait_for_offline

PACKAGE = "org.offlineconvert.android.nativeapp"
android_native.PACKAGE = PACKAGE
screens = Path(os.environ["RUNNER_TEMP"]) / "screens"


def expect(pattern, timeout=35):
    end = time.monotonic() + timeout
    labels = []
    while time.monotonic() < end:
        try:
            labels = [n.get(k, "") for n in screen().iter("node") if n.get("package") == PACKAGE
                      for k in ("text", "content-desc") if n.get(k)]
        except (subprocess.SubprocessError, ElementTree.ParseError):
            continue
        if any(re.search(pattern, x, re.I) for x in labels):
            print("Observed", pattern)
            return
    raise AssertionError((pattern, labels[:20]))


def click(pattern):
    tap(pattern, PACKAGE, timeout=22)


def start():
    adb("shell", "am", "force-stop", PACKAGE)
    adb("shell", "am", "start", "-W", "-n", PACKAGE + "/org.offlineconvert.android.NativeMain")


def open_downloads():
    # Android remembers the last folder per caller. Opening the drawer there
    # exposes two "Downloads" labels (current title and drawer destination).
    for _ in range(3):
        time.sleep(.6)
        nodes = [n for n in screen().iter("node") if "documentsui" in n.get("package", "")]
        if any(n.get("text") == "Downloads" for n in nodes):
            print("DocumentsUI is in Downloads")
            return
        if nodes:
            downloads()
    raise AssertionError("Could not open Downloads")


def source(path):
    remote = "/sdcard/Download/" + path.name
    adb("push", str(path), remote)
    adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", "file://" + remote)
    click("^Choose files$")
    open_downloads()
    tap("^" + re.escape(path.name) + r"(?:$|[,\n])", "documentsui", timeout=30)
    expect("^Choose output format")


def search(term):
    click("^Search formats")
    adb("shell", "input", "text", term)


def save():
    click("^Convert$")
    open_downloads()
    android_native.confirm_save()


def svgz(tmp):
    start()
    path = tmp / 'sample.svg'
    raw = b'<svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"><rect width="1" height="1"/></svg>'
    path.write_bytes(raw)
    source(path)
    click("^Choose output format")
    search("svgz")
    click(r"^SVGZ(?:$| )")
    save()
    expect("1 file saved")
    out = adb("shell", "find /storage/emulated/0/Download -iname 'sample*.svgz*' -type f")
    adb("pull", out, str(tmp / "saved.svgz"))
    import gzip
    assert gzip.decompress((tmp / "saved.svgz").read_bytes()) == raw
    print("DocumentsUI SVG → SVGZ preserved source bytes")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as tmp:
        svgz(Path(tmp))
        wait_for_offline()
