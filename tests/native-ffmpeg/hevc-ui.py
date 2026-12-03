"""Two lossless saves and one limit rejection via the Android and WebView UI."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time

sys.path.insert(0, "tests")
import android_aiff_comparison as test

app = os.environ.get("HEVC_TEST_PACKAGE", "org.offlineconvert.android")
ui = test.ui
dest = "/sdcard/Download/"
source_ext = "yuv4mpegpipe"


def fixture(path, w, h, count, num, den):
    frames = [
        bytes((x*3 + y*5 + i*19) % 220 + 16 for y in range(h) for x in range(w))
        + bytes([100+i]) * (w*h//4) + bytes([157-i]) * (w*h//4)
        for i in range(count)
    ]
    path.write_bytes(f"YUV4MPEG2 W{w} H{h} F{num}:{den} Ip A1:1 C420jpeg\n".encode("ascii")
                     + b"".join(b"FRAME\n" + frame for frame in frames))
    return b"".join(frames)


def choose_format():
    end = time.monotonic() + 95
    search_attempts = 0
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
        elif pattern.startswith(r"\.hevc"):
            search = next((n for n in nodes if app in n.get("package", "") and test.valid(n)
                           and (n.get("class") == "android.widget.EditText" or
                                any("search output formats" in v.casefold() for v in test.labels_of(n)))), None)
            pill = next((n for label, n in choices if re.fullmatch(r"\d+ output formats?", label)), None)
            if search_attempts < 2 and ((search is not None and ui.press_node(search)) or
                                        (pill is not None and ui.press_node(pill))):
                time.sleep(.7)
                ui.adb("shell", "input", "text", "hevc")
                search_attempts += 1
            else:
                cards = [ui.bounds(n) for label, n in choices if label.startswith(".")]
                if len(cards) > 2:
                    y1 = min(c[1] for c in cards)
                    y2 = max(c[3] for c in cards)
                    ui.adb("shell", "input", "swipe", "450", str(y2 - 20), "450", str(y1 + 20), "440")
        time.sleep(.4)
    raise AssertionError(f"Cannot select {pattern}. Labels: {sorted(labels)[:80]}")


def check(path, expected, width, height, frames):
    details = json.loads(subprocess.check_output(["ffprobe", "-v", "error", "-show_streams", "-of", "json", path]))
    stream, = details["streams"]
    assert (stream["codec_name"], stream["width"], stream["height"]) == ("hevc", width, height)
    decoded = subprocess.check_output(["ffmpeg", "-v", "error", "-i", path, "-f", "rawvideo", "-pix_fmt", "yuv420p", "-"])
    assert decoded == expected, (len(decoded), len(expected))
    print(f"HEVC decoded {frames} frames {width}x{height}, {len(decoded)} YUV bytes exact, SHA-256:",
          hashlib.sha256(decoded).hexdigest())
    print("Saved HEVC bytes:", path.stat().st_size, "SHA-256:", hashlib.sha256(path.read_bytes()).hexdigest())


def run_case(name, width, height, frames, num, den, rejected=False):
    with tempfile.TemporaryDirectory() as temporary:
        source = Path(temporary) / (name + "." + source_ext)
        expected = fixture(source, width, height, frames, num, den)
        ui.adb("shell", "am", "force-stop", app)
        assert ui.adb("shell", "pm", "clear", app) == "Success"
        assert ui.adb("shell", "pm", "clear", "com.google.android.documentsui") == "Success"
        ui.adb("shell", "wm", "size", "900x1600")
        ui.adb("shell", "wm", "density", "200")
        for animation_setting in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
            ui.adb("shell", "settings", "put", "global", animation_setting, "0")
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
        if app.endswith(".hevctestdiag"):
            ui.tap(r"HEVC Test R2.*x86_64.*FFmpeg/x265 JNI.*ready", app, 30)
        ui.tap(r"Select files to convert|Tap to select a file|Click to select a file", app, 100)
        test.visit_downloads(source.name)
        ui.tap("^" + re.escape(source.name) + r"(?:$|[,\n])", "documentsui")
        choose_format()
        if rejected:
            ui.tap(r"Native HEVC input rejected.*Frame count or duration outside limits", app, 35)
            log = ui.adb("logcat", "-d", "-s", "NativeFFmpeg:I")
            assert "HEVC input rejected: Frame count or duration outside limits" in log
            assert "libx265 HEVC encoded" not in log
            print(log, flush=True)
            assert "Chose converter web_worker_FFmpeg for FFmpeg" not in ui.adb("logcat", "-d", "-s", "chromium:I")
            return
        ui.tap(r"^Save file$", app, 55)
        native_logs = ui.adb("logcat", "-d", "-s", "NativeFFmpeg:I")
        print(native_logs, flush=True)
        assert f"libx265 HEVC encoded {frames} frames, {width}x{height} at {num}/{den}" in native_logs
        ui.downloads()
        time.sleep(1)
        result = ui.adb("shell", "am", "instrument", "-w", "test.picker/.Save")
        print("DocumentsUI native save:", result, flush=True)
        assert "system_save=true" in result
        target = Path(temporary) / (name + ".hevc")
        status = []
        for attempt in range(22):
            paths = ui.adb("shell", "find /storage/emulated/0/ -type f 2>/dev/null; true").splitlines()
            for saved in paths:
                if name not in saved or saved.endswith("." + source_ext):
                    continue
                # Read the file bytes instead of relying on ADB sync's stat from the FUSE view.
                read = subprocess.run(["adb", "exec-out", "cat", saved], capture_output=True)
                if read.returncode == 0 and read.stdout:
                    print("Actual DocumentsUI destination:", saved, "bytes:", len(read.stdout), flush=True)
                    target.write_bytes(read.stdout)
                    check(target, expected, width, height, frames)
                    assert "Chose converter web_worker_FFmpeg for FFmpeg" not in ui.adb("logcat", "-d", "-s", "chromium:I")
                    ui.wait_for_offline()
                    return
                if attempt in (1, 6, 14):
                    print("Saved-file read diagnostic:", saved, read.returncode,
                          len(read.stdout), read.stderr.decode(errors="replace"), flush=True)
                    print(ui.adb("shell", "ls", "-l", saved), flush=True)
            if attempt in (1, 6, 14):
                nodes = list(test.live_screen().iter("node"))
                status = [v for n in nodes for v in test.labels_of(n) if ":id/" not in v]
                print("Save state:", status[-25:], "Files:", paths[-10:], flush=True)
                if any("documentsui" in n.get("package", "") and
                       any(v.casefold() == "save" for v in test.labels_of(n)) for n in nodes):
                    ui.adb("shell", "am", "instrument", "-w", "test.picker/.Save")
            time.sleep(1)
        raise AssertionError(f"DocumentsUI did not save the HEVC destination: {status[-20:]}")


if __name__ == "__main__":
    failures = []
    cases = [("native-small", 128, 96, 7, 24, 1, False),
             ("native-too-many", 64, 64, 13, 25, 1, True)]
    for case in cases:
        try:
            run_case(*case)
        except (AssertionError, subprocess.SubprocessError) as error:
            print(f"{case[0]} failed: {error}", flush=True)
            failures.append(case[0])
    assert not failures, failures
