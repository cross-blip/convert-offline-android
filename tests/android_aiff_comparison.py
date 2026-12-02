"""Verify a fresh F-Droid candidate on the same offline Android 15 device."""
import hashlib
import json
import math
import re
import struct
import subprocess
import tempfile
import time
import uuid
import wave
from pathlib import Path
from xml.etree import ElementTree
import android_webview as ui


def make_wav(path):
    data = b"".join(struct.pack("<h", round(12000 * math.sin(2 * math.pi * 440 * i / 8000))) for i in range(800))
    with wave.open(str(path), "wb") as wav:
        wav.setparams((1, 2, 8000, 0, "NONE", "PCM"))
        wav.writeframes(data)
    return data


def verify_output(path, expected):
    media = path.read_bytes()
    assert media[:4] == b"FORM" and media[8:12] == b"AIFF"
    meta = json.loads(subprocess.check_output(["ffprobe", "-v", "error", "-show_streams", "-show_format", "-of", "json", path]))
    stream, = meta["streams"]
    assert meta["format"]["format_name"] == "aiff"
    assert (stream["codec_name"], stream["sample_rate"], stream["channels"]) == ("pcm_s16be", "8000", 1)
    decoded = subprocess.check_output(["ffmpeg", "-v", "error", "-i", path, "-map", "0:a:0", "-f", "s16le", "-"])
    assert decoded == expected, "PCM samples differ"
    print("AIFF bytes:", len(media), "sha256:", hashlib.sha256(media).hexdigest())
    print("800/800 PCM samples exact, 8000 Hz mono S16, PCM SHA-256:", hashlib.sha256(decoded).hexdigest())


def select_pair(app):
    deadline = time.monotonic() + 140
    prev = None
    searched = False
    labels = {}
    while time.monotonic() < deadline:
        try:
            nodes = list(ui.screen().iter("node"))
        except (ElementTree.ParseError, subprocess.SubprocessError):
            time.sleep(.5)
            continue
        picker = any("documentsui" in n.get("package", "") for n in nodes)
        target = "documentsui" if picker else app
        labels = {v.casefold(): n for n in nodes if target in n.get("package", "")
                  for k in ("text", "content-desc", "resource-id") if (v := n.get(k))}
        if picker:
            pattern = r"open|select|done|ok|.*:id/(?:action_menu_select|button_select)"
        elif "next" in labels:
            pattern = r"next" if "selected input format: wav" in labels else r"\.wav\b.*"
        elif "selected input format: wav" in labels and any(re.fullmatch(r"selected output format: aiff?", k) for k in labels):
            pattern = r"convert|start conversion"
        else:
            pattern = r"\.aiff?\b.*"
        key = next((k for k in labels if re.fullmatch(pattern, k)), None)
        if not key and not picker and "next" not in labels and not searched:
            search = next((n for n in nodes if n.get("package") == app and
                           n.get("class") == "android.widget.EditText"), None)
            if search is not None and ui.press_node(search):
                ui.adb("shell", "input", "text", "aif")
                ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
                searched = True
        if key:
            node = labels[key]
            sig = key, ui.bounds(node)
            if sig == prev and ui.press_node(node):
                print(f"Tapped {key!r} in {target}", flush=True)
                if key in ("convert", "start conversion"):
                    return
                prev = None
            else:
                prev = sig
        time.sleep(.3)
    raise AssertionError(f"Could not select WAV → AIFF: {list(labels)[:45]}")


def conversion_log(stem, app):
    success = r"Successfully converted to " + re.escape(stem) + r"\.aiff?\b"
    end = time.monotonic() + 90
    while time.monotonic() < end:
        console = ui.adb("logcat", "-d", "-s", "chromium:I")
        try:
            nodes = ui.screen().iter("node")
        except (ElementTree.ParseError, subprocess.SubprocessError):
            nodes = ()
        lines = [n.get(k, "") for n in nodes if n.get("package") == app for k in ("text", "content-desc") if n.get(k)]
        # The accessible log can expose the plugin and its message as adjacent nodes.
        evidence = re.search(r"\[FFmpeg\]\s*" + success, " ".join(lines), re.I)
        if evidence is None:
            evidence = re.search(r"\[FFmpeg\]\s*" + success, console, re.I)
        if evidence:
            print("Android conversion log:", evidence.group(), flush=True)
            for line in console.splitlines():
                if re.search(r"Chose converter .*FFmpeg for FFmpeg|Converting wav .+ aiff using .*FFmpeg", line, re.I):
                    print(line, flush=True)
            return
        time.sleep(1)
    raise AssertionError("No FFmpeg-tagged success message for the selected input in the conversion log")


def main():
    stem = "compare-" + uuid.uuid4().hex[:10]
    app = "org.offlineconvert.android"
    with tempfile.TemporaryDirectory() as d:
        path = Path(d) / (stem + ".wav")
        pcm = make_wav(path)
        dest = "/sdcard/Download/"
        ui.wait_for_offline()
        assert ui.adb("shell", "settings", "get", "global", "airplane_mode_on") == "1"
        print("Airplane mode = 1, active default network = none, input SHA-256:", hashlib.sha256(path.read_bytes()).hexdigest())
        ui.adb("push", str(path), dest + path.name)
        ui.adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", "file://" + dest + path.name)
        ui.adb("logcat", "-c")
        ui.adb("shell", "am", "start", "-n", app + "/.Start")
        ui.tap(r"Select files to convert|Tap to select a file|Click to select a file", app, 180)
        ui.downloads()
        ui.tap("^" + re.escape(path.name) + r"(?:$|[,\n])", "documentsui")
        select_pair(app)
        conversion_log(stem, app)
        ui.tap(r"^Save (?:1 )?file$", app, 180)
        ui.downloads()
        ui.tap(r"^SAVE$|:id/button_save$", "documentsui")
        target = Path(d) / "saved.aif"
        for _ in range(60):
            for ext in (".aif", ".aiff"):
                proc = subprocess.run(["adb", "pull", dest + stem + ext, str(target)], capture_output=True)
                if proc.returncode == 0 and target.stat().st_size >= len(pcm):
                    verify_output(target, pcm)
                    ui.wait_for_offline()
                    return
            time.sleep(1)
        raise AssertionError("No AIFF output saved by Android DocumentsUI")


if __name__ == "__main__":
    main()
