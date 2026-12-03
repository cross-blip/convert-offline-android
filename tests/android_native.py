"""Validate the Android-native converter via DocumentsUI without WebView or networking."""
import json
import re
import subprocess
import tempfile
import time
import uuid
from xml.etree import ElementTree
from pathlib import Path

from android_webview import adb, downloads, press_node, screen, tap, wait_for_offline


PACKAGE = "org.offlineconvert.android.nativeapp"
ACTIVITY = PACKAGE + "/org.offlineconvert.android.NativeMain"


def fixture(path, *arguments):
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", *arguments, str(path)], check=True)


def wait_for_output(device_path, local):
    until = time.monotonic() + 90
    while time.monotonic() < until:
        result = subprocess.run(["adb", "pull", device_path, str(local)], capture_output=True)
        if result.returncode == 0 and local.stat().st_size > 0:
            probe = subprocess.run(
                ["ffprobe", "-v", "error", "-show_streams", "-of", "json", str(local)],
                capture_output=True, text=True,
            )
            if probe.returncode == 0:
                return {stream["codec_name"] for stream in json.loads(probe.stdout)["streams"]}
        time.sleep(1)
    raise AssertionError(f"Could not read the completed output from {device_path}")


def confirm_save():
    until = time.monotonic() + 90
    last = []
    while time.monotonic() < until:
        try:
            nodes = list(screen().iter("node"))
        except (subprocess.SubprocessError, ElementTree.ParseError):
            time.sleep(1)
            continue
        packages = {node.get("package", "") for node in nodes}
        if PACKAGE in packages and not any("documentsui" in name for name in packages):
            return
        last = [(node.get("text"), node.get("bounds")) for node in nodes if node.get("text")]
        for node in nodes:
            if "documentsui" in node.get("package", "") and node.get("text", "").casefold() == "save":
                if press_node(node):
                    print(f"Tapped picker Save at {node.get('bounds')}", flush=True)
                    break
        time.sleep(1)
    raise AssertionError(f"Android's file picker did not finish saving. Visible controls: {last}")


def convert(source, label, extension, codecs):
    folder = "/sdcard/Download/"
    device_name = source.stem + "-" + uuid.uuid4().hex[:6] + source.suffix
    inbox = folder + device_name
    output = folder + Path(device_name).stem + "." + extension
    adb("push", str(source), inbox)
    try:
        adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
            "-d", "file://" + inbox)
        adb("shell", "am", "force-stop", PACKAGE)
        adb("shell", "am", "start", "-n", ACTIVITY)
        tap(r"^Choose files$", PACKAGE, 150)
        downloads()
        tap(r"^" + re.escape(device_name) + r"(?:$|[,\n])", "documentsui")
        tap(r"^Output format · " + re.escape(device_name) + r"$", PACKAGE)
        tap(r"^" + re.escape(label) + r"$", PACKAGE)
        tap(r"^Convert and save$", PACKAGE)
        downloads()
        confirm_save()
        actual = wait_for_output(output, source.parent / ("result-" + source.stem + "." + extension))
        assert codecs == actual, f"{source.name} → {label}: expected {codecs}, got {actual}"
        print(f"{source.suffix} → {label} saved and verified: {sorted(actual)}", flush=True)
    finally:
        adb("shell", "rm", "-f", inbox, output)


def main():
    wait_for_offline()
    provider = adb("shell", "dumpsys", "webviewupdate")
    assert re.search(r"Current WebView package.*(?:is |: )(?:null|none)\b", provider, re.I), provider
    manifest = adb("shell", "dumpsys", "package", PACKAGE)
    assert "android.permission.INTERNET" not in manifest
    with tempfile.TemporaryDirectory() as temp:
        root = Path(temp)
        name = "native-test-" + uuid.uuid4().hex[:8]
        wav = root / (name + "-audio.wav")
        png = root / (name + "-image.png")
        video = root / (name + "-video.mkv")
        fixture(wav, "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=8000", "-t", "0.5")
        fixture(png, "-f", "lavfi", "-i", "color=red:s=64x64", "-frames:v", "1", "-threads", "1")
        fixture(video, "-f", "lavfi", "-i", "testsrc2=s=96x96:r=8",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
                "-t", "1", "-c:v", "libx264", "-c:a", "aac", "-threads", "2")
        convert(wav, "FLAC", "flac", {"flac"})
        convert(wav, "MP3", "mp3", {"mp3"})
        convert(png, "WebP", "webp", {"webp"})
        convert(video, "MP4 (HEVC)", "mp4", {"hevc", "aac"})
        convert(video, "WebM (VP9)", "webm", {"vp9", "opus"})


if __name__ == "__main__":
    main()
