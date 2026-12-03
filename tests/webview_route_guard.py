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


def live_screen():
    # Android can return a null accessibility root during DocumentsUI and WebView transitions.
    deadline = time.monotonic() + 40
    last = None
    while time.monotonic() < deadline:
        try:
            return ui.screen()
        except (ElementTree.ParseError, subprocess.SubprocessError) as exc:
            last = exc
            time.sleep(.5)
    raise RuntimeError("No stable Android accessibility snapshot for 40 seconds") from last


def labels_of(node):
    return [v for k in ("text", "content-desc", "resource-id") if (v := node.get(k))]


def visit_downloads(filename=None):
    """Confirm the current directory using the DocumentsUI toolbar, not drawer text."""
    deadline = time.monotonic() + 65
    chose_root = False
    while time.monotonic() < deadline:
        tree = live_screen()
        native = [n for n in tree.iter("node") if "documentsui" in n.get("package", "")]
        if filename and any(filename in labels_of(n) and valid(n) for n in native):
            return
        if chose_root and filename is None and any(
            n.get("resource-id", "").endswith("/button_save") and valid(n) for n in native
        ) and not any(n.get("resource-id", "").endswith("/roots_list") and valid(n) for n in native):
            print("Confirmed system save dialog after choosing Downloads", flush=True)
            return
        for node in tree.iter("node"):
            if "documentsui" not in node.get("package", ""):
                continue
            if node.get("resource-id", "").endswith(("/toolbar", "/breadcrumb")):
                if any("Downloads" in labels_of(n) for n in node.iter("node")):
                    print("DocumentsUI confirmed Downloads directory", flush=True)
                    return
        drawer = next((n for n in tree.iter("node") if "documentsui" in n.get("package", "")
                       and n.get("resource-id", "").endswith(("/roots_list", "/roots_sidebar"))), None)
        if drawer is not None:
            entry = next((n for n in drawer.iter("node") if "Downloads" in labels_of(n) and valid(n)), None)
            if entry is not None:
                chose_root = ui.press_node(entry)
        else:
            opener = next((n for n in tree.iter("node") if "documentsui" in n.get("package", "")
                           and any(re.fullmatch("Show roots|Open navigation drawer|Show navigation", v, re.I)
                                   for v in labels_of(n)) and valid(n)), None)
            if opener is not None:
                ui.press_node(opener)
                ui.tap("^Downloads$", "documentsui", 10)
                chose_root = True
        time.sleep(.7)
    raise AssertionError("Downloads directory not confirmed by the system picker")


def valid(node):
    left, top, right, bottom = ui.bounds(node)
    return right > left and bottom > top and node.get("enabled") != "false"


def select_pair(app):
    deadline = time.monotonic() + 140
    searched = False
    prev = None
    diagnostic = None
    while time.monotonic() < deadline:
        tree = live_screen()
        nodes = list(tree.iter("node"))
        picker = any("documentsui" in n.get("package", "") for n in nodes)
        package = "documentsui" if picker else app
        entries = [(v.casefold(), n) for n in nodes if package in n.get("package", "")
                   for v in labels_of(n)]
        labels = {v for v, n in entries}
        if picker:
            pattern = r"open|select|done|ok|.*:id/(?:action_menu_select|button_select)"
        elif "selected input format: wav" in labels and any(re.fullmatch(r"selected output format: aiff?", v) for v in labels):
            pattern = r"convert|start conversion"
        elif "selected input format: wav" in labels and any(re.fullmatch(r"\d+ output formats?", v) for v in labels):
            pattern = r"\.aiff?\b.*"
        elif "next" in labels and "selected input format: wav" in labels:
            pattern = r"next"
        else:
            pattern = r"\.wav\b.*"

        candidates = [(v, n) for v, n in entries if re.fullmatch(pattern, v)]
        available = next(((v, n) for v, n in candidates if valid(n)), None)
        state = (pattern, [(v, ui.bounds(n)) for v, n in candidates[:4]])
        if state != diagnostic:
            print("Target and visible bounds:", state, flush=True)
            diagnostic = state
        if available:
            label, node = available
            sig = label, ui.bounds(node)
            if sig == prev and ui.press_node(node):
                print(f"Tapped {label!r} in {package}", flush=True)
                if label in ("convert", "start conversion"):
                    return
                prev = None
            else:
                prev = sig
        elif pattern.startswith(r"\.aif") and not searched:
            search = next((n for v, n in entries if n.get("class") == "android.widget.EditText" and valid(n)), None)
            if search is not None and ui.press_node(search):
                ui.adb("shell", "input", "text", "aif")
                searched = True
            else:
                visible = [ui.bounds(n) for v, n in entries if v.startswith(".") and valid(n)]
                if len(visible) >= 2:
                    left, top, right, bottom = visible[0]
                    x = (left + right) // 2
                    y = max(box[3] for box in visible)
                    ui.adb("shell", "input", "swipe", str(x), str(y-4), str(x), str(top+4), "350")
        time.sleep(.4)
    raise AssertionError(f"Could not select WAV → AIFF: {diagnostic}, controls: {sorted(labels)[:50]}")



import sys
version, target = sys.argv[1:]
app = "org.offlineconvert.android"
ui.adb("shell","pm","clear","com.google.android.documentsui")
ui.wait_for_offline()
assert ui.adb("shell","settings","get","global","airplane_mode_on") == "1"
with tempfile.TemporaryDirectory() as d:
    source = Path(d)/("diagnostic-"+uuid.uuid4().hex[:8]+".wav")
    make_wav(source)
    inbox = "/sdcard/Download/"+source.name
    ui.adb("push",str(source),inbox)
    ui.adb("shell","am","broadcast","-a","android.intent.action.MEDIA_SCANNER_SCAN_FILE","-d","file://"+inbox)
    ui.adb("logcat","-c")
    ui.adb("shell","am","start","-n",app+"/.Start")
    ui.tap(r"Select files to convert|Tap to select a file|Click to select a file",app,100)
    visit_downloads(source.name)
    ui.tap("^"+re.escape(source.name)+r"(?:$|[,\n])","documentsui")
    (select_pair if target=="AIFF" else ui.start_flac_conversion)(app)
    for _ in range(18):
        labels = [s for n in live_screen().iter("node") if n.get("package")==app for s in labels_of(n)]
        console = ui.adb("logcat","-d","-s","chromium:I")
        evidence = " ".join(labels) + "\n" + console
        error = re.search(r"No available conversion route between these formats\. Android System WebView lacks the multithreading FFmpeg requires\.", evidence)
        if target=="AIFF" and error:
            assert sum(error.group() in s for s in labels) == 1, labels
            assert "can\x27t run without multithreading!" not in evidence and not re.search(r"Chose converter .* for FFmpeg",console), evidence[-3000:]
            print(f"RESULT {version} WAV → AIFF: FFmpeg: {error.group()}",flush=True)
            break
        if "Save file" in labels:
            if target=="AIFF":
                assert re.search(r"\[FFmpeg\].*Successfully converted",evidence,re.I), labels[-30:]
            print(f"RESULT {version} WAV → {target}: conversion complete, Save file visible",flush=True)
            break
    else:
        raise AssertionError(f"No decisive result for {version} {target}: {labels[-40:]}")
