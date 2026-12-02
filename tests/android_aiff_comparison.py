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


def conversion_log(stem, app):
    success = r"Successfully converted to " + re.escape(stem) + r"\.aiff?\b"
    end = time.monotonic() + 90
    while time.monotonic() < end:
        console = ui.adb("logcat", "-d", "-s", "chromium:I")
        try:
            nodes = live_screen().iter("node")
        except (ElementTree.ParseError, subprocess.SubprocessError):
            nodes = ()
        lines = [n.get(k, "") for n in nodes if n.get("package") == app for k in ("text", "content-desc") if n.get(k)]
        # The accessible log can expose the plugin and its message as adjacent nodes.
        evidence = re.search(r"\[FFmpeg\]\s*" + success, " ".join(lines), re.I)
        if evidence is None:
            evidence = re.search(r"\[FFmpeg\]\s*" + success, console, re.I)
        if evidence is None:
            route = r"Converting wav .{1,3} aiff? using [\w-]*FFmpeg converter"
            evidence = re.search(route, " ".join(lines), re.I) or re.search(route, console, re.I)
        if evidence:
            print("Android conversion log:", evidence.group(), flush=True)
            for line in console.splitlines():
                if re.search(r"Chose converter .*FFmpeg for FFmpeg|Converting wav .+ aiff using .*FFmpeg", line, re.I):
                    print(line, flush=True)
            return True
        time.sleep(1)
    print("Conversion log did not expose an FFmpeg route. Visible log excerpt:", lines[-80:], flush=True)
    return False


def main():
    stem = "compare-" + uuid.uuid4().hex[:10]
    app = "org.offlineconvert.android"
    with tempfile.TemporaryDirectory() as d:
        path = Path(d) / (stem + ".wav")
        pcm = make_wav(path)
        dest = "/sdcard/Download/"
        # The default 320x640 display clipped format cards and transient drawer rows.
        ui.adb("shell", "wm", "size", "900x1600")
        ui.adb("shell", "wm", "density", "200")
        for key in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
            ui.adb("shell", "settings", "put", "global", key, "0")
        assert ui.adb("shell", "pm", "clear", "com.google.android.documentsui") == "Success"
        ui.adb("shell", "cmd", "connectivity", "airplane-mode", "enable")
        ui.adb("shell", "svc", "wifi", "disable")
        ui.adb("shell", "svc", "data", "disable")
        ui.wait_for_offline()
        assert ui.adb("shell", "settings", "get", "global", "airplane_mode_on") == "1"
        print("Airplane mode = 1, active default network = none, input SHA-256:", hashlib.sha256(path.read_bytes()).hexdigest())
        ui.adb("push", str(path), dest + path.name)
        ui.adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", "file://" + dest + path.name)
        ui.adb("logcat", "-c")
        ui.adb("shell", "am", "start", "-n", app + "/.Start")
        ui.tap(r"Select files to convert|Tap to select a file|Click to select a file", app, 180)
        visit_downloads(path.name)
        ui.tap("^" + re.escape(path.name) + r"(?:$|[,\n])", "documentsui")
        select_pair(app)
        handler_proved = conversion_log(stem, app)
        ui.tap(r"^Save file$", app, 100)
        ui.downloads()
        # Perform the system button's accessibility click instead of an interpolated screen coordinate.
        time.sleep(1)
        result = ui.adb("shell","am","instrument","-w","test.picker/.Save")
        print("DocumentsUI Save action:", result, flush=True)
        assert "system_save=true" in result, ui.adb("logcat","-d","-s","PickerTest:I")

        target = Path(d) / "saved.aif"
        observed = []
        for attempt in range(24):
            paths = ui.adb("shell", "find /storage/emulated/0/ -type f 2>/dev/null; true").splitlines()
            matches = [p for p in paths if stem in p and not p.endswith(".wav")]
            for saved in matches:
                proc = subprocess.run(["adb", "pull", saved, str(target)], capture_output=True)
                if proc.returncode == 0 and target.stat().st_size >= len(pcm):
                    print("Actual DocumentsUI destination:", saved, flush=True)
                    verify_output(target, pcm)
                    assert handler_proved, "Saved audio verified, actual FFmpeg handler not proven"
                    ui.wait_for_offline()
                    return
            if attempt in (1, 6, 18):
                nodes = list(live_screen().iter("node"))
                observed = [v for n in nodes for v in labels_of(n) if v and (not ":id/" in v)]
                print("Save state:", observed[-40:], "Visible storage files:", paths[-20:], flush=True)
                # During the folder transition the first coordinate tap can land before the save button settles.
                button = next((n for n in nodes if "documentsui" in n.get("package","") and
                               n.get("resource-id","").endswith("/button_save") and valid(n)), None)
                if button is not None:
                    ui.press_node(button)
            time.sleep(1)
        raise AssertionError("No AIFF output saved by Android DocumentsUI")


if __name__ == "__main__":
    main()
