"""One three-frame lossless conversion via the actual Android and WebView UI."""
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time

sys.path.insert(0, "tests")
import android_aiff_comparison as test

app = "org.offlineconvert.android"
ui = test.ui
dest = "/sdcard/Download/"
source_ext = "yuv4mpegpipe"


def fixture(path):
    w, h = 192, 128
    frames = [
        bytes((x*3 + y*5 + i*19) % 220 + 16 for y in range(h) for x in range(w))
        + bytes([100+i]) * (w*h//4) + bytes([157-i]) * (w*h//4)
        for i in range(3)
    ]
    path.write_bytes(b"YUV4MPEG2 W192 H128 F25:1 Ip A1:1 C420jpeg\n"
                     + b"".join(b"FRAME\n" + frame for frame in frames))
    return b"".join(frames)


def choose_format():
    end = time.monotonic() + 95
    searched = False
    previous = None
    while time.monotonic() < end:
        nodes = list(test.live_screen().iter("node"))
        package = "documentsui" if any("documentsui" in n.get("package", "") for n in nodes) else app
        choices = [(value.casefold(), n) for n in nodes if package in n.get("package", "")
                   for value in test.labels_of(n) if test.valid(n)]
        labels = {label for label, _ in choices}
        if package == "documentsui":
            pattern = r"open|select|done|ok|.*:id/(?:action_menu_select|button_select)"
        elif "selected output format: hevc" in labels:
            pattern = r"convert|start conversion"
        elif any(re.fullmatch(r"\d+ output formats?", v) for v in labels):
            pattern = r"\.hevc\b.*"
        elif "selected input format: yuv4mpegpipe" in labels and "next" in labels:
            pattern = r"next"
        else:
            pattern = r"\.yuv4mpegpipe\b.*"
        candidate = next(((label, n) for label, n in choices if re.fullmatch(pattern, label)), None)
        if candidate is not None:
            label, n = candidate
            state = (label, ui.bounds(n))
            if state == previous and ui.press_node(n):
                print("Tapped", label, "in", package, flush=True)
                if label in ("convert", "start conversion"):
                    return
                previous = None
            else:
                previous = state
        elif pattern.startswith(r"\.hevc") and not searched:
            search = next((n for _, n in choices if n.get("class") == "android.widget.EditText"), None)
            if search is not None and ui.press_node(search):
                ui.adb("shell", "input", "text", "hevc")
                searched = True
        time.sleep(.4)
    raise AssertionError(f"Cannot select {pattern}. Labels: {sorted(labels)[:80]}")


def check(path, expected):
    details = json.loads(subprocess.check_output(["ffprobe", "-v", "error", "-show_streams", "-of", "json", path]))
    stream, = details["streams"]
    assert (stream["codec_name"], stream["width"], stream["height"]) == ("hevc", 192, 128)
    decoded = subprocess.check_output(["ffmpeg", "-v", "error", "-i", path, "-f", "rawvideo", "-pix_fmt", "yuv420p", "-"])
    assert decoded == expected, (len(decoded), len(expected))
    print("HEVC decoded 3 frames, 110592/110592 YUV bytes exact, YUV SHA-256:",
          hashlib.sha256(decoded).hexdigest())
    print("Saved HEVC bytes:", path.stat().st_size, "SHA-256:", hashlib.sha256(path.read_bytes()).hexdigest())


def main():
    with tempfile.TemporaryDirectory() as temporary:
        source = Path(temporary) / ("native-video." + source_ext)
        expected = fixture(source)
        ui.adb("shell", "wm", "size", "900x1600")
        ui.adb("shell", "wm", "density", "200")
        for name in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
            ui.adb("shell", "settings", "put", "global", name, "0")
        ui.adb("shell", "cmd", "connectivity", "airplane-mode", "enable")
        ui.adb("shell", "svc", "wifi", "disable")
        ui.adb("shell", "svc", "data", "disable")
        ui.wait_for_offline()
        assert ui.adb("shell", "settings", "get", "global", "airplane_mode_on") == "1"
        print("Airplane mode enabled, no active default network")
        ui.adb("push", str(source), dest + source.name)
        ui.adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
               "-d", "file://" + dest + source.name)
        ui.adb("logcat", "-c")
        ui.adb("shell", "am", "start", "-n", app + "/.Start")
        ui.tap(r"Select files to convert|Tap to select a file|Click to select a file", app, 100)
        test.visit_downloads(source.name)
        ui.tap("^" + re.escape(source.name) + r"(?:$|[,\n])", "documentsui")
        choose_format()
        ui.tap(r"^Save file$", app, 55)
        native_logs = ui.adb("logcat", "-d", "-s", "NativeFFmpeg:I")
        print(native_logs, flush=True)
        assert "libx265 HEVC encoded 3 frames" in native_logs
        ui.downloads()
        time.sleep(1)
        result = ui.adb("shell", "am", "instrument", "-w", "test.picker/.Save")
        print("DocumentsUI native save:", result, flush=True)
        assert "system_save=true" in result
        target = Path(temporary) / "native-video.hevc"
        for _ in range(30):
            pull = subprocess.run(["adb", "pull", dest + target.name, str(target)], capture_output=True)
            if pull.returncode == 0 and target.stat().st_size > 0:
                check(target, expected)
                ui.wait_for_offline()
                return
            time.sleep(1)
        raise AssertionError("DocumentsUI did not save the HEVC destination")


if __name__ == "__main__":
    main()
