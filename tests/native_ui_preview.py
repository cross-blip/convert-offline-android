"""Offline, uninstrumented preview smoke test with Android's own file picker."""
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

PACKAGE = "org.offlineconvert.android.nativeapp.preview"
android_native.PACKAGE = PACKAGE
screens = Path(os.environ["RUNNER_TEMP"]) / "screens"


def capture(name):
    time.sleep(.65)
    (screens / f"{name}.png").write_bytes(subprocess.check_output(["adb", "exec-out", "screencap", "-p"]))
    print("Captured", name)


def contact_sheet():
    from PIL import Image
    files = sorted(screens.glob("*.png"))
    for start in range(0, len(files), 4):
        group = files[start:start+4]
        sheet = Image.new("RGB", (318 * len(group), 660), "#acb8c9")
        for index, file in enumerate(group):
            frame = Image.open(file)
            frame.thumbnail((316, 660))
            sheet.paste(frame, (318 * index, 0))
        data = io.BytesIO()
        sheet.save(data, "JPEG", quality=85)
        value = base64.b64encode(data.getvalue()).decode()
        for i in range(0, len(value), 3600):
            print(f"UIJPEG{start} " + value[i:i+3600])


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


def exercise(tmp):
    wait_for_offline()
    assert adb("shell", "settings", "get", "global", "airplane_mode_on") == "1"
    print("Airplane mode, no active default network")
    start()
    expect("^Choose files$")
    capture("01-home")
    tone = b"".join(struct.pack("<h", int(11000*math.sin(i*2*math.pi*440/44100))) for i in range(44100))

    def wav(name, seconds):
        path = tmp / name
        with wave.open(str(path), "wb") as target:
            target.setparams((1, 2, 44100, 44100*seconds, "NONE", ""))
            for _ in range(seconds):
                target.writeframesraw(tone)
        return path

    source(wav("Melody.wav", 1))
    capture("02-file")
    click("^Choose output format")
    expect("^Search formats")
    capture("03-formats")
    search("zzzzz")
    expect("No matching format")
    click("^Clear search")
    adb("shell", "input", "text", "flac")
    click("^(?-i:FLAC)(?:$| )")
    expect("^Convert$")
    capture("04-ready")
    if any(n.get("text") == "Output settings" for n in screen().iter("node")):
        click("^Output settings$")
        expect("Sample rate")
        click("^Cancel$")
    save()
    expect("1 file saved", 65)
    capture("05-saved")
    out = adb("shell", "find /storage/emulated/0/Download -iname 'Melody*.flac*' -type f").splitlines()
    assert len(out) == 1, out
    adb("pull", out[0], str(tmp / "saved.flac"))
    assert (tmp / "saved.flac").read_bytes().startswith(b"fLaC")
    raw = subprocess.check_output(["flac", "-dcs", "--force-raw-format", "--endian=little",
                                   "--sign=signed", str(tmp / "saved.flac")])
    assert raw == tone
    print("WAV -> saved FLAC: 44100/44100 PCM samples match")
    click("^Conversion log$")
    expect("^Copy log$")
    capture("06-log")
    click("^Copy log$")
    click("^Close$")
    click("^Share$")
    time.sleep(1)
    assert any("intentresolver" in n.get("package", "") or "Chooser" in n.get("resource-id", "")
               or "Share" in n.get("text", "") and n.get("package") != PACKAGE for n in screen().iter("node"))
    print("Android share sheet opened")
    adb("shell", "input", "keyevent", "BACK")


def error_case(tmp):
    start()
    broken = tmp / "Broken.wav"
    broken.write_bytes(b"This is not a WAV stream.")
    source(broken)
    click("^File options")
    click("^Choose conversion steps")
    search("flac")
    click(r"^FLAC\s+·\s+\.flac$")
    click("^Use these steps$")
    save()
    expect("Conversion or save failed", 60)
    capture("07-error")
    click("^Conversion log$")
    expect("Broken.wav")
    click("^Close$")


def cancel_case(tmp):
    start()
    path = tmp / "Concert.wav"
    with wave.open(str(path), "wb") as target:
        target.setparams((1, 2, 44100, 44100*1200, "NONE", ""))
        block = os.urandom(88200)
        for _ in range(1200):
            target.writeframesraw(block)
    source(path)
    click("^Choose output format")
    search("mp3")
    click("^(?-i:MP3)(?:$| )")
    click("^Convert$")
    open_downloads()
    tap("^Save$", "documentsui")
    expect("^Cancel conversion$")
    capture("08a-progress")
    click("^Cancel conversion$")
    expect("Conversion cancelled", 40)
    capture("08b-cancel")


def language_case(tmp):
    start()
    click("^More options$")
    click("^App language$")
    click("^Türkçe$")
    expect("^Dosya seç$")
    capture("09-turkish")
    adb("shell", "cmd", "uimode", "night", "yes")
    adb("shell", "wm", "size", "900x1900")
    adb("shell", "settings", "put", "system", "font_scale", "1.3")
    time.sleep(2)
    start()
    expect("^Dosya seç$")
    capture("10-dark-large-tr")
    click("^Diğer seçenekler$")
    expect("Uygulama dili")
    capture("11-menu")
    wait_for_offline()


if __name__ == "__main__":
    if "--contact-sheet" in sys.argv:
        contact_sheet()
    else:
        import traceback
        failures = []
        for case in (exercise, error_case, cancel_case, language_case):
            try:
                with tempfile.TemporaryDirectory() as tmp:
                    case(Path(tmp))
            except Exception:
                traceback.print_exc()
                capture("99-" + case.__name__)
                failures.append(case.__name__)
        assert not failures, failures
